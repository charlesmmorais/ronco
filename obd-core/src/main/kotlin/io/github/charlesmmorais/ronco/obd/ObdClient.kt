package io.github.charlesmmorais.ronco.obd

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class VehicleInfo(
    val vin: String?,
    val elmVersion: String,
    val protocol: String,
    val ecus: List<String>,
    val supportedPids: Set<Int>,
)

data class FreezeFrame(val triggerDtc: String?, val readings: List<Reading>)

/**
 * API de alto nível sobre o ELM327. Todas as operações passam por um [Mutex]: o painel, a IA e as
 * telas podem pedir dados ao mesmo tempo sem embaralhar as respostas no fio.
 */
class ObdClient(val elm: Elm327, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    var supported: Set<Int> = emptySet(); private set
    var ecus: List<String> = emptyList(); private set
    private val isCan get() = elm.family != ProtocolFamily.LEGACY

    /** Prefere a ECU do motor (7E8 / menor endereço). */
    private fun primary(messages: List<EcuMessage>) = messages.minByOrNull { it.ecu }

    private suspend fun request(cmd: String, header: String? = null, timeoutMs: Long = 2_000): List<EcuMessage> {
        elm.setHeader(header)
        return when (val r = elm.query(cmd, timeoutMs)) {
            is ElmResult.Ok -> r.messages
            is ElmResult.NoData -> emptyList()
            is ElmResult.Error -> throw ObdException(r.reason)
        }
    }

    suspend fun connect(profile: VehicleProfile, onStep: (String) -> Unit = {}): VehicleInfo = lock.withLock {
        elm.initialize(profile.preferredProtocol, onStep)
        onStep("Descobrindo sensores disponíveis")
        val sup = mutableSetOf<Int>()
        val ecuSet = sortedSetOf<String>()
        var base = 0x00
        while (true) {
            val msgs = request("01%02X".format(base))
            msgs.forEach { ecuSet += it.ecu }
            val m = msgs.filter { it.data.size >= 6 && it.data[0] == 0x41 && it.data[1] == base }
            if (m.isEmpty()) break
            var next = false
            for (msg in m) {
                for (i in 0 until 32) {
                    val byte = msg.data[2 + i / 8]
                    if (byte and (0x80 shr (i % 8)) != 0) {
                        val pid = base + i + 1
                        if (pid % 0x20 == 0) next = true else sup += pid
                    }
                }
            }
            if (!next || base >= 0xC0) break
            base += 0x20
        }
        supported = sup
        ecus = ecuSet.toList()
        onStep("Lendo identificação (VIN)")
        val vin = runCatching { readVinLocked() }.getOrNull()
        VehicleInfo(vin, elm.version, elm.protocolName, ecus, sup)
    }

    private suspend fun readVinLocked(): String? {
        val m = primary(request("0902", timeoutMs = 3_000).filter { it.data.size > 3 && it.data[0] == 0x49 }) ?: return null
        val bytes = if (isCan) m.data.drop(3) else m.data.drop(2)
        val vin = bytes.map { it.toChar() }.filter { it.isLetterOrDigit() }.joinToString("")
        return vin.takeLast(17).takeIf { it.length == 17 }
    }

    suspend fun readPids(defs: List<PidDef>): List<Reading> = lock.withLock {
        defs.mapNotNull { def -> runCatching { readPidLocked(def) }.getOrNull() }
    }

    private suspend fun readPidLocked(def: PidDef): Reading? {
        val m = primary(request("01%02X".format(def.pid)).filter {
            it.data.size >= 2 + def.bytes && it.data[0] == 0x41 && it.data[1] == def.pid
        }) ?: return null
        val v = def.decode(m.data.copyOfRange(2, 2 + def.bytes))
        return Reading(def.key, def.name, v, def.unit, clock())
    }

    suspend fun readExtended(pid: ExtendedPid): Reading? = lock.withLock {
        try {
            val raw = readRawLocked(pid.header, pid.command) ?: return@withLock null
            val v = Formula(pid.formula).evaluate(raw)
            if (v.isNaN()) null else Reading(pid.key, pid.name, v, pid.unit, clock())
        } finally { elm.setHeader(null) }
    }

    /** Lê os bytes de dados (sem o eco) de um pedido de leitura. Usado pelo Laboratório. */
    suspend fun readRaw(header: String?, command: String): IntArray? = lock.withLock {
        try { readRawLocked(header, command) } finally { elm.setHeader(null) }
    }

    private suspend fun readRawLocked(header: String?, command: String): IntArray? {
        val svc = command.substring(0, 2).uppercase()
        require(svc in ExtendedPid.ALLOWED_SERVICES) { "Serviço $svc bloqueado (somente leitura)" }
        val echo = command.chunked(2).map { it.toInt(16) }.toMutableList()
        echo[0] = echo[0] + 0x40
        val m = request(command, header).firstOrNull { msg ->
            msg.data.size >= echo.size && echo.indices.all { msg.data[it] == echo[it] }
        } ?: return null
        return m.data.copyOfRange(echo.size, m.data.size)
    }

    suspend fun readDtcs(): List<Dtc> = lock.withLock {
        val out = mutableListOf<Dtc>()
        for ((cmd, kind) in listOf("03" to DtcKind.STORED, "07" to DtcKind.PENDING, "0A" to DtcKind.PERMANENT)) {
            val resp = cmd.toInt(16) + 0x40
            val msgs = runCatching { request(cmd, timeoutMs = 3_000) }.getOrDefault(emptyList())
            for (m in msgs.filter { it.data.isNotEmpty() && it.data[0] == resp }) {
                DtcDecoder.parseList(m.data, isCan).forEach { out += Dtc(it, kind, m.ecu) }
            }
        }
        out.distinctBy { it.code to it.kind }
    }

    /** Modo 04: apaga códigos e freeze frame e reinicia os monitores. Só chamar com confirmação do usuário. */
    suspend fun clearDtcs(): Boolean = lock.withLock {
        request("04", timeoutMs = 5_000).any { it.data.isNotEmpty() && it.data[0] == 0x44 }
    }

    suspend fun readMonitors(): MonitorStatus? = lock.withLock {
        val m = primary(request("0101").filter { it.data.size >= 6 && it.data[0] == 0x41 && it.data[1] == 0x01 })
            ?: return@withLock null
        MonitorDecoder.decode(m.data.copyOfRange(2, 6))
    }

    suspend fun readFreezeFrame(): FreezeFrame? = lock.withLock {
        val trig = primary(request("020200").filter { it.data.size >= 5 && it.data[0] == 0x42 && it.data[1] == 0x02 })
        val dtc = trig?.let { DtcDecoder.decode(it.data[3], it.data[4]) } ?: return@withLock null
        val wanted = listOf(0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0F, 0x10, 0x11, 0x0E)
        val readings = wanted.filter { it in supported }.mapNotNull { pid ->
            val def = Pids.byPid[pid] ?: return@mapNotNull null
            val m = primary(runCatching { request("02%02X00".format(pid)) }.getOrDefault(emptyList())
                .filter { it.data.size >= 3 + def.bytes && it.data[0] == 0x42 && it.data[1] == pid }) ?: return@mapNotNull null
            Reading(def.key, def.name, def.decode(m.data.copyOfRange(3, 3 + def.bytes)), def.unit, clock())
        }
        FreezeFrame(dtc, readings)
    }

    suspend fun batteryVoltage(): Double? = lock.withLock { runCatching { elm.batteryVoltage() }.getOrNull() }
}

class ObdException(message: String) : Exception(message)
