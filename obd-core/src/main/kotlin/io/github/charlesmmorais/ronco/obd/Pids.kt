package io.github.charlesmmorais.ronco.obd

/** Definição de um PID do modo 01 (dados ao vivo) do SAE J1979. */
data class PidDef(
    val pid: Int,
    val key: String,
    val name: String,
    val unit: String,
    val bytes: Int,
    val min: Double,
    val max: Double,
    val decimals: Int = 0,
    val decode: (IntArray) -> Double,
)

private fun ab(d: IntArray) = d[0] * 256 + d[1]
private fun pct(a: Int) = a * 100.0 / 255
private fun trim(a: Int) = (a - 128) * 100.0 / 128

object Pids {
    val all: List<PidDef> = listOf(
        PidDef(0x04, "engine_load", "Carga do motor", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x05, "coolant_temp", "Temperatura do motor", "°C", 1, -40.0, 130.0) { it[0] - 40.0 },
        PidDef(0x06, "stft_b1", "Correção curta (STFT)", "%", 1, -25.0, 25.0, 1) { trim(it[0]) },
        PidDef(0x07, "ltft_b1", "Correção longa (LTFT)", "%", 1, -25.0, 25.0, 1) { trim(it[0]) },
        PidDef(0x0A, "fuel_pressure", "Pressão de combustível", "kPa", 1, 0.0, 765.0) { it[0] * 3.0 },
        PidDef(0x0B, "map", "Pressão do coletor (MAP)", "kPa", 1, 0.0, 255.0) { it[0].toDouble() },
        PidDef(0x0C, "rpm", "Rotação", "rpm", 2, 0.0, 7000.0) { ab(it) / 4.0 },
        PidDef(0x0D, "speed", "Velocidade", "km/h", 1, 0.0, 200.0) { it[0].toDouble() },
        PidDef(0x0E, "timing_advance", "Avanço de ignição", "°", 1, -10.0, 60.0, 1) { it[0] / 2.0 - 64 },
        PidDef(0x0F, "intake_temp", "Temperatura do ar admitido", "°C", 1, -40.0, 90.0) { it[0] - 40.0 },
        PidDef(0x10, "maf", "Fluxo de ar (MAF)", "g/s", 2, 0.0, 120.0, 2) { ab(it) / 100.0 },
        PidDef(0x11, "throttle", "Posição da borboleta", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x14, "o2_b1s1_v", "Sonda B1S1 (tensão)", "V", 2, 0.0, 1.275, 3) { it[0] / 200.0 },
        PidDef(0x15, "o2_b1s2_v", "Sonda pós-catalisador (B1S2)", "V", 2, 0.0, 1.275, 3) { it[0] / 200.0 },
        PidDef(0x1F, "run_time", "Tempo desde a partida", "s", 2, 0.0, 65535.0) { ab(it).toDouble() },
        PidDef(0x21, "dist_mil", "Distância com luz de falha", "km", 2, 0.0, 65535.0) { ab(it).toDouble() },
        PidDef(0x2F, "fuel_level", "Nível de combustível", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x31, "dist_since_clear", "Distância desde que os códigos foram apagados", "km", 2, 0.0, 65535.0) { ab(it).toDouble() },
        PidDef(0x33, "baro", "Pressão atmosférica", "kPa", 1, 0.0, 255.0) { it[0].toDouble() },
        PidDef(0x34, "lambda_b1s1", "Sensor A/F B1S1 (lambda)", "λ", 4, 0.0, 2.0, 3) { ab(it) * 2.0 / 65536 },
        PidDef(0x3C, "cat_temp_b1s1", "Temperatura do catalisador", "°C", 2, -40.0, 1000.0) { ab(it) / 10.0 - 40 },
        PidDef(0x42, "module_voltage", "Tensão da ECU", "V", 2, 0.0, 16.0, 2) { ab(it) / 1000.0 },
        PidDef(0x43, "abs_load", "Carga absoluta", "%", 2, 0.0, 200.0) { ab(it) * 100.0 / 255 },
        PidDef(0x44, "cmd_equiv_ratio", "Mistura comandada (φ)", "φ", 2, 0.5, 1.5, 3) { ab(it) * 2.0 / 65536 },
        PidDef(0x45, "rel_throttle", "Borboleta relativa", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x46, "ambient_temp", "Temperatura ambiente", "°C", 1, -40.0, 60.0) { it[0] - 40.0 },
        PidDef(0x47, "abs_throttle_b", "Borboleta B", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x49, "accel_pedal_d", "Pedal do acelerador", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x4C, "cmd_throttle", "Borboleta comandada", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x52, "ethanol_pct", "Etanol no combustível", "%", 1, 0.0, 100.0) { pct(it[0]) },
        PidDef(0x5C, "oil_temp", "Temperatura do óleo", "°C", 1, -40.0, 150.0) { it[0] - 40.0 },
        PidDef(0x5E, "fuel_rate", "Consumo instantâneo (ECU)", "L/h", 2, 0.0, 50.0, 2) { ab(it) / 20.0 },
        PidDef(0xA6, "odometer", "Hodômetro", "km", 4, 0.0, 2e6, 1) {
            ((it[0].toLong() shl 24) or (it[1].toLong() shl 16) or (it[2].toLong() shl 8) or it[3].toLong()) / 10.0
        },
    )
    val byPid = all.associateBy { it.pid }
    val byKey = all.associateBy { it.key }

    /** Ordem de prioridade do painel: o que muda rápido é lido a cada ciclo. */
    val fastKeys = listOf("rpm", "speed", "engine_load", "throttle", "maf", "map", "stft_b1")
}

/** Leitura decodificada. */
data class Reading(val key: String, val name: String, val value: Double, val unit: String, val timestamp: Long) {
    fun formatted(decimals: Int = 0): String = if (decimals == 0) "%.0f".format(value) else "%.${decimals}f".format(value)
}
