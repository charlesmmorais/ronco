package io.github.charlesmmorais.ronco.obd

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * ELM327 falso que imita um Yaris 1.3 em CAN 11 bit, com cabeçalhos ligados.
 * Serve para desenvolver sem carro, para a demonstração do app e para os testes.
 * O motor “anda” num ciclo de 3 minutos: marcha lenta → aceleração → cruzeiro → desaceleração.
 */
class SimulatedElm(
    private val clock: () -> Long = System::currentTimeMillis,
    var stored: MutableList<String> = mutableListOf("P0171", "P0420"),
    var pending: MutableList<String> = mutableListOf("P0128"),
    /** Começa a simulação neste segundo do ciclo (útil para demos e capturas de tela). */
    private val startAtSecond: Double = 0.0,
) : ObdTransport {
    private val t0 = clock()
    private var header = "7DF"
    private var headersOn = false
    var vin = "9BRBD3HE0L0123456"
    var batteryRunning = 14.1
    var coolantOverride: Double? = null

    private val supportedPids = setOf(
        0x01, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x15, 0x1F, 0x21,
        0x2F, 0x31, 0x33, 0x34, 0x42, 0x44, 0x46, 0x49
    )

    private fun seconds() = (clock() - t0) / 1000.0 + startAtSecond

    private data class State(val rpm: Double, val speed: Double, val throttle: Double, val load: Double, val coolant: Double, val maf: Double)

    private fun state(): State {
        val s = seconds()
        val phase = s % 180
        val speed = when {
            phase < 30 -> 0.0
            phase < 60 -> (phase - 30) / 30 * 80
            phase < 150 -> 80 + 6 * sin(phase / 9)
            else -> max(0.0, 80 - (phase - 150) / 30 * 80)
        }
        val accel = phase in 30.0..60.0
        val rpm = if (speed < 1) 760 + 15 * sin(s * 2) else 800 + speed * 15 + (if (accel) 900.0 else 0.0)
        val throttle = if (speed < 1) 0.0 else if (accel) 45.0 else if (phase > 150) 0.0 else 14.0
        val load = if (speed < 1) 22.0 else if (accel) 70.0 else if (phase > 150) 12.0 else 35.0
        val coolant = coolantOverride ?: min(91.0, 25 + s / 2.5)
        val maf = rpm / 120 * 1.329 * 0.88 * 1.17 * load / 100 * 2.2
        return State(rpm, speed, throttle, load, coolant, maf)
    }

    override suspend fun send(command: String, timeoutMs: Long): String {
        val c = command.uppercase().replace(" ", "")
        if (c.startsWith("AT")) return at(c)
        val resp = obd(c) ?: return "NO DATA\r\r"
        return resp.joinToString("\r", postfix = "\r\r")
    }

    override fun close() {}

    private fun at(c: String): String = when {
        c == "ATZ" -> { header = "7DF"; headersOn = false; "\r\rELM327 v1.5\r\r" }
        c == "ATI" -> "ELM327 v1.5\r\r"
        c == "ATDPN" -> "A6\r\r"
        c == "ATRV" -> "%.1fV\r\r".format(if (state().rpm > 0) batteryRunning else 12.6)
        c.startsWith("ATSH") -> { header = c.removePrefix("ATSH"); "OK\r\r" }
        c == "ATH1" -> { headersOn = true; "OK\r\r" }
        c == "ATH0" -> { headersOn = false; "OK\r\r" }
        else -> "OK\r\r"
    }

    private fun hex(vararg b: Int) = b.joinToString(" ") { "%02X".format(it and 0xFF) }

    /** Monta quadros ISO-TP com cabeçalho. */
    private fun frames(ecu: String, payload: List<Int>): List<String> {
        val h = if (headersOn) "$ecu " else ""
        if (payload.size <= 7) return listOf(h + hex(payload.size, *payload.toIntArray()))
        val out = mutableListOf(h + hex(0x10 or (payload.size shr 8), payload.size and 0xFF, *payload.take(6).toIntArray()))
        var seq = 1
        payload.drop(6).chunked(7).forEach { chunk ->
            out += h + hex(0x20 or (seq and 0x0F), *chunk.toIntArray(), *IntArray(7 - chunk.size)); seq++
        }
        return out
    }

    private fun encodeDtc(code: String): List<Int> {
        val letter = "PCBU".indexOf(code[0])
        val a = (letter shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        return listOf(a, code.substring(3).toInt(16))
    }

    private fun pidData(pid: Int, st: State): List<Int>? {
        fun w(x: Double) = x.roundToInt().coerceIn(0, 65535).let { listOf(it shr 8, it and 0xFF) }
        fun b(x: Double) = listOf(x.roundToInt().coerceIn(0, 255))
        return when (pid) {
            0x01 -> listOf(if (stored.isNotEmpty()) 0x80 or stored.size else 0, 0x07, 0x65, 0x04 or 0x01)
            0x04 -> b(st.load * 2.55)
            0x05 -> b(st.coolant + 40)
            0x06 -> b(128 + (2 + 3 * sin(seconds())) * 1.28)
            0x07 -> b(128 + 8.6 * 1.28) // LTFT +8.6%: combina com o P0171 gravado
            0x0B -> b(if (st.speed < 1) 32.0 else 30 + st.load * 0.7)
            0x0C -> w(st.rpm * 4)
            0x0D -> b(st.speed)
            0x0E -> b((12 + st.speed / 10 + 64) * 2)
            0x0F -> b(32.0 + 40)
            0x10 -> w(st.maf * 100)
            0x11 -> b(st.throttle * 2.55)
            0x15 -> listOf(130, 0xFF)
            0x1F -> w(seconds())
            0x21 -> w(37.0)
            0x2F -> b(62 * 2.55)
            0x31 -> w(1840.0)
            0x33 -> b(89.0)
            0x34 -> w(32768.0 * (1.0 + 0.02 * sin(seconds() * 3))) + w((128 + 0.0) * 256)
            0x42 -> w((if (st.rpm > 0) batteryRunning else 12.6) * 1000)
            0x44 -> w(32768.0 * (if (st.throttle > 40) 1.12 else 1.0))
            0x46 -> b(27.0 + 40)
            0x49 -> b(st.throttle * 2.55 * 0.9)
            else -> null
        }
    }

    private fun bitmap(base: Int): List<Int> {
        var bits = 0L
        for (i in 1..32) if (base + i in supportedPids || (i == 32 && supportedPids.any { it > base + 32 })) bits = bits or (1L shl (32 - i))
        return listOf((bits shr 24).toInt() and 0xFF, (bits shr 16).toInt() and 0xFF, (bits shr 8).toInt() and 0xFF, bits.toInt() and 0xFF)
    }

    private fun obd(c: String): List<String>? {
        if (c.length < 2 || c.any { !(it.isDigit() || it in 'A'..'F') }) return listOf("?")
        val bytes = c.chunked(2).map { it.toInt(16) }
        val st = state()
        val toEngine = header == "7DF" || header == "7E0"
        val toTrans = header == "7DF" || header == "7E1"
        return when (bytes[0]) {
            0x01 -> {
                val pid = bytes.getOrNull(1) ?: return null
                val out = mutableListOf<String>()
                if (pid % 0x20 == 0) {
                    if (toEngine) out += frames("7E8", listOf(0x41, pid) + bitmap(pid))
                    if (toTrans && pid == 0) out += frames("7E9", listOf(0x41, 0, 0x18, 0x00, 0x00, 0x00))
                } else if (toEngine) pidData(pid, st)?.let { out += frames("7E8", listOf(0x41, pid) + it) }
                out.ifEmpty { null }
            }
            0x02 -> {
                val pid = bytes.getOrNull(1) ?: return null
                if (!toEngine || stored.isEmpty()) return null
                if (pid == 0x02) frames("7E8", listOf(0x42, 0x02, 0x00) + encodeDtc(stored.first()))
                else {
                    val frozen = State(2150.0, 64.0, 18.0, 41.0, 88.0, 9.5)
                    pidData(pid, frozen)?.let { frames("7E8", listOf(0x42, pid, 0x00) + it) }
                }
            }
            0x03, 0x07, 0x0A -> {
                if (!toEngine) return null
                val list = when (bytes[0]) { 0x07 -> pending; else -> stored }
                frames("7E8", listOf(bytes[0] + 0x40, list.size) + list.flatMap { encodeDtc(it) })
            }
            0x04 -> { if (!toEngine) return null; stored.clear(); pending.clear(); frames("7E8", listOf(0x44)) }
            0x09 -> if (bytes.getOrNull(1) == 0x02 && toEngine) frames("7E8", listOf(0x49, 0x02, 0x01) + vin.map { it.code }) else null
            0x21 -> if (header == "7E1" && bytes.getOrNull(1) == 0x82) {
                val cvt = min(85.0, 30 + seconds() / 4)
                frames("7E9", listOf(0x61, 0x82, (cvt + 40).roundToInt()))
            } else null
            else -> null
        }
    }

}
