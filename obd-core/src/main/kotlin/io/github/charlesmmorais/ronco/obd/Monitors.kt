package io.github.charlesmmorais.ronco.obd

data class Monitor(val name: String, val supported: Boolean, val complete: Boolean)

data class MonitorStatus(
    val milOn: Boolean,
    val dtcCount: Int,
    val compressionIgnition: Boolean,
    val monitors: List<Monitor>,
) {
    val readyForInspection: Boolean get() = monitors.filter { it.supported }.count { !it.complete } <= 1
}

object MonitorDecoder {
    private val spark = listOf(
        "Catalisador", "Catalisador aquecido", "Sistema evaporativo (EVAP)", "Ar secundário",
        "Ar-condicionado (gás)", "Sondas lambda", "Aquecedor das sondas", "EGR / VVT"
    )
    private val diesel = listOf(
        "Catalisador NMHC", "Catalisador NOx/SCR", "?", "Pressão de turbo",
        "?", "Sensor de gases de escape", "Filtro de partículas (DPF)", "EGR / VVT"
    )

    /** [d] = bytes A..D da resposta do PID 01 01 (sem o eco "41 01"). */
    fun decode(d: IntArray): MonitorStatus {
        val a = d[0]; val b = d[1]; val c = d[2]; val dd = d[3]
        val ci = (b and 0x08) != 0
        val list = mutableListOf(
            Monitor("Falhas de combustão (misfire)", b and 0x01 != 0, b and 0x10 == 0),
            Monitor("Sistema de combustível", b and 0x02 != 0, b and 0x20 == 0),
            Monitor("Componentes", b and 0x04 != 0, b and 0x40 == 0),
        )
        val names = if (ci) diesel else spark
        for (bit in 0..7) {
            if (names[bit] == "?") continue
            list += Monitor(names[bit], c and (1 shl bit) != 0, dd and (1 shl bit) == 0)
        }
        return MonitorStatus((a and 0x80) != 0, a and 0x7F, ci, list)
    }
}
