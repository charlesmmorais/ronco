package io.github.charlesmmorais.ronco.obd

import kotlinx.coroutines.delay

/** Família do protocolo detectado — define como ler os cabeçalhos das respostas. */
enum class ProtocolFamily { CAN_11, CAN_29, LEGACY }

/** Número de protocolo do ELM (ATDPN) → descrição. */
val ELM_PROTOCOLS = mapOf(
    '1' to "SAE J1850 PWM", '2' to "SAE J1850 VPW", '3' to "ISO 9141-2",
    '4' to "ISO 14230-4 KWP (5 baud)", '5' to "ISO 14230-4 KWP (rápido)",
    '6' to "ISO 15765-4 CAN 11 bit 500 kbps", '7' to "ISO 15765-4 CAN 29 bit 500 kbps",
    '8' to "ISO 15765-4 CAN 11 bit 250 kbps", '9' to "ISO 15765-4 CAN 29 bit 250 kbps",
    'A' to "SAE J1939 CAN"
)

/** Uma mensagem já remontada (ISO-TP) vinda de uma ECU. */
data class EcuMessage(val ecu: String, val data: IntArray) {
    override fun equals(other: Any?) = other is EcuMessage && other.ecu == ecu && other.data.contentEquals(data)
    override fun hashCode() = ecu.hashCode() * 31 + data.contentHashCode()
    override fun toString() = "$ecu: " + data.joinToString(" ") { "%02X".format(it) }
}

sealed class ElmResult {
    data class Ok(val messages: List<EcuMessage>, val raw: String) : ElmResult()
    data class NoData(val raw: String) : ElmResult()
    data class Error(val reason: String, val raw: String) : ElmResult()
}

private val ERROR_MARKERS = listOf(
    "UNABLE TO CONNECT", "CAN ERROR", "BUS ERROR", "BUS BUSY", "FB ERROR", "DATA ERROR",
    "BUFFER FULL", "STOPPED", "<RX ERROR", "ACT ALERT", "LV RESET", "LP ALERT"
)

/**
 * Sessão com o ELM327: inicialização, detecção de protocolo e leitura das respostas com cabeçalhos
 * (ATH1), o que permite separar ECUs (motor 7E8, câmbio 7E9…) e remontar mensagens multi-quadro.
 */
class Elm327(private val transport: ObdTransport) {
    var version: String = "?"; private set
    var protocolNumber: Char = '0'; private set
    var family: ProtocolFamily = ProtocolFamily.CAN_11; private set
    val protocolName get() = ELM_PROTOCOLS[protocolNumber] ?: "Desconhecido"
    private var currentHeader: String? = null

    /** Log circular dos últimos comandos (útil para depurar adaptadores clones). */
    val log = ArrayDeque<String>()
    private fun remember(line: String) { log.addLast(line); while (log.size > 200) log.removeFirst() }

    suspend fun at(cmd: String, timeoutMs: Long = 2_000): String {
        val r = transport.send(cmd, timeoutMs).trim()
        remember("> $cmd\n$r")
        return r
    }

    /**
     * Sequência de inicialização robusta para clones v1.5/v2.1.
     * @param preferredProtocol protocolo sugerido pelo perfil do veículo ('6' para o Yaris); '0' = automático.
     */
    suspend fun initialize(preferredProtocol: Char = '0', onStep: (String) -> Unit = {}) {
        onStep("Reiniciando o adaptador")
        val reset = at("ATZ", 4_000)
        delay(300)
        version = reset.lines().map { it.trim() }.firstOrNull { it.startsWith("ELM") }
            ?: at("ATI").lines().firstOrNull { it.isNotBlank() }?.trim() ?: "?"
        onStep("Configurando ($version)")
        at("ATE0"); at("ATL0"); at("ATS1"); at("ATH1"); at("ATAT1")
        runCatching { at("ATST64") } // timeout 400 ms
        onStep("Procurando o protocolo do carro")
        val ok = tryProtocol(preferredProtocol) || (preferredProtocol != '0' && tryProtocol('0'))
        if (!ok) throw IllegalStateException("O carro não respondeu. Confira se a ignição está ligada.")
        val dpn = at("ATDPN").trim().uppercase()
        protocolNumber = dpn.lastOrNull { it.isLetterOrDigit() } ?: '6'
        family = when (protocolNumber) {
            '6', '8' -> ProtocolFamily.CAN_11
            '7', '9', 'A' -> ProtocolFamily.CAN_29
            else -> ProtocolFamily.LEGACY
        }
        onStep("Conectado: $protocolName")
    }

    private suspend fun tryProtocol(p: Char): Boolean {
        at("ATSP$p")
        val r = query("0100", 8_000) // a busca automática pode demorar
        return r is ElmResult.Ok
    }

    suspend fun setHeader(header: String?) {
        val h = header ?: defaultHeader()
        if (h == currentHeader) return
        at("ATSH$h"); currentHeader = h
    }

    private fun defaultHeader() = when (family) {
        ProtocolFamily.CAN_11 -> "7DF"
        ProtocolFamily.CAN_29 -> "18DB33F1"
        ProtocolFamily.LEGACY -> "686AF1"
    }

    suspend fun batteryVoltage(): Double? =
        at("ATRV").filter { it.isDigit() || it == '.' }.toDoubleOrNull()

    /** Envia um pedido OBD em hexadecimal (ex.: "010C") e devolve as mensagens por ECU. */
    suspend fun query(command: String, timeoutMs: Long = 2_000): ElmResult {
        val raw = transport.send(command, timeoutMs)
        remember("> $command\n${raw.trim()}")
        return parse(raw)
    }

    fun parse(raw: String): ElmResult {
        val lines = raw.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            .filterNot { it.startsWith("SEARCHING") || it.startsWith("BUS INIT") || it == "OK" }
        if (lines.isEmpty() || lines.any { it.contains("NO DATA") }) return ElmResult.NoData(raw)
        ERROR_MARKERS.firstOrNull { m -> lines.any { it.contains(m) } }?.let { return ElmResult.Error(it, raw) }
        if (lines.any { it == "?" }) return ElmResult.Error("Comando não reconhecido", raw)
        val messages = assemble(lines)
        return if (messages.isEmpty()) ElmResult.NoData(raw) else ElmResult.Ok(messages, raw)
    }

    internal fun assemble(lines: List<String>): List<EcuMessage> {
        val frames = linkedMapOf<String, MutableList<IntArray>>()
        for (line in lines) {
            val tokens = line.split(' ').filter { it.isNotEmpty() }
            if (tokens.isEmpty() || tokens.any { t -> t.any { !it.isHexDigit() } }) continue
            when (family) {
                ProtocolFamily.CAN_11 -> {
                    if (tokens[0].length != 3 || tokens.size < 2) continue
                    frames.getOrPut(tokens[0]) { mutableListOf() }.add(tokens.drop(1).toBytes())
                }
                ProtocolFamily.CAN_29 -> {
                    if (tokens.size < 5) continue
                    frames.getOrPut(tokens[3]) { mutableListOf() }.add(tokens.drop(4).toBytes())
                }
                ProtocolFamily.LEGACY -> {
                    if (tokens.size < 5) continue
                    // 3 bytes de cabeçalho + dados + checksum
                    frames.getOrPut(tokens[2]) { mutableListOf() }.add(tokens.subList(3, tokens.size - 1).toBytes())
                }
            }
        }
        return frames.map { (ecu, list) ->
            if (family == ProtocolFamily.LEGACY) EcuMessage(ecu, mergeLegacy(list)) else EcuMessage(ecu, isoTp(list))
        }.filter { it.data.isNotEmpty() }.sortedBy { it.ecu }
    }

    private fun mergeLegacy(list: List<IntArray>): IntArray {
        if (list.size == 1) return list[0]
        val service = list[0][0]
        val out = list[0].toMutableList()
        for (f in list.drop(1)) out += if (f.isNotEmpty() && f[0] == service) f.drop(1) else f.toList()
        return out.toIntArray()
    }

    private fun isoTp(frames: List<IntArray>): IntArray {
        val out = mutableListOf<Int>()
        var total = -1
        for (f in frames) {
            if (f.isEmpty()) continue
            when (f[0] shr 4) {
                0 -> { val len = f[0] and 0x0F; return f.copyOfRange(1, minOf(f.size, 1 + len)) }
                1 -> { total = ((f[0] and 0x0F) shl 8) or f[1]; out.clear(); out += f.drop(2) }
                2 -> out += f.drop(1)
            }
        }
        return (if (total >= 0) out.take(total) else out).toIntArray()
    }

    private fun Char.isHexDigit() = this in '0'..'9' || this in 'A'..'F' || this in 'a'..'f'
    private fun List<String>.toBytes() = IntArray(size) { this[it].toInt(16) }
}
