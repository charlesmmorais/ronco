package io.github.charlesmmorais.ronco.obd

import kotlin.math.abs
import kotlin.math.sqrt

enum class Severity(val label: String) { INFO("Informação"), WARNING("Atenção"), CRITICAL("Pare com segurança") }

data class Insight(val id: String, val severity: Severity, val title: String, val detail: String)

/** Estatística incremental (Welford) de um sinal em uma condição de operação. */
data class BaselineStat(val key: String, val n: Long = 0, val mean: Double = 0.0, val m2: Double = 0.0) {
    fun add(x: Double): BaselineStat {
        val n1 = n + 1
        val d = x - mean
        val mean1 = mean + d / n1
        return copy(n = n1, mean = mean1, m2 = m2 + d * (x - mean1))
    }
    val std: Double get() = if (n > 1) sqrt(m2 / (n - 1)) else 0.0
}

/**
 * Regras de bom senso + linha de base aprendida do próprio carro.
 * A linha de base só usa a condição “marcha lenta com motor quente”, que é comparável entre dias.
 */
class InsightEngine(initial: Map<String, BaselineStat> = emptyMap()) {
    private val baselines = initial.toMutableMap()
    val baselineSnapshot: Map<String, BaselineStat> get() = baselines.toMap()

    private val learned = mapOf(
        "rpm" to 80.0, "ltft_b1" to 4.0, "stft_b1" to 6.0, "maf" to 0.8, "engine_load" to 8.0, "battery" to 0.4
    )

    fun isWarmIdle(v: Map<String, Double>): Boolean =
        (v["speed"] ?: 1.0) == 0.0 && (v["rpm"] ?: 0.0) in 500.0..1100.0 && (v["coolant_temp"] ?: 0.0) >= 80

    fun evaluate(v: Map<String, Double>, milOn: Boolean = false, runSeconds: Double? = null): List<Insight> {
        val out = mutableListOf<Insight>()
        val rpm = v["rpm"] ?: 0.0
        val running = rpm > 400

        v["coolant_temp"]?.let { t ->
            if (t >= 112) out += Insight("overheat", Severity.CRITICAL, "Motor superaquecendo (${t.toInt()} °C)",
                "Pare em local seguro, desligue o motor e não abra o reservatório quente. Verifique nível de líquido e ventoinha.")
            else if (t >= 105) out += Insight("hot", Severity.WARNING, "Motor mais quente que o normal (${t.toInt()} °C)",
                "Fique de olho. Se passar de 110 °C, pare. Causas comuns: líquido baixo, ventoinha, válvula termostática.")
            if (running && t < 70 && (runSeconds ?: 0.0) > 15 * 60 && (v["speed"] ?: 0.0) > 30)
                out += Insight("thermostat", Severity.WARNING, "Motor não aquece (${t.toInt()} °C após 15 min)",
                    "Sinal típico de válvula termostática presa aberta. Aumenta o consumo e pode gerar P0128.")
        }
        v["battery"]?.let { bv ->
            if (running && bv < 13.0) out += Insight("charging_low", Severity.WARNING, "Carga baixa com motor ligado (%.1f V)".format(bv),
                "O alternador deveria manter ~13,5–14,7 V. Verifique correia, alternador e conexões da bateria.")
            if (running && bv > 15.0) out += Insight("charging_high", Severity.WARNING, "Tensão alta (%.1f V)".format(bv),
                "Possível regulador do alternador com defeito. Pode danificar a bateria e a eletrônica.")
            if (!running && bv < 12.2) out += Insight("battery_weak", if (bv < 11.8) Severity.WARNING else Severity.INFO,
                "Bateria fraca em repouso (%.1f V)".format(bv), "Bateria carregada fica em ~12,6 V. Abaixo de 12,2 V pode falhar na partida.")
        }
        val ltft = v["ltft_b1"]; val stft = v["stft_b1"]
        if (running && ltft != null) {
            val total = ltft + (stft ?: 0.0)
            if (ltft > 10 || total > 15) out += Insight("lean", if (total > 25) Severity.WARNING else Severity.INFO,
                "Motor compensando mistura pobre (LTFT %+.0f%%)".format(ltft),
                "A ECU está adicionando combustível. Suspeitos: entrada falsa de ar, sensor MAF sujo, bico injetor ou bomba. Pode anteceder P0171.")
            if (ltft < -10 || total < -15) out += Insight("rich", if (total < -25) Severity.WARNING else Severity.INFO,
                "Motor compensando mistura rica (LTFT %+.0f%%)".format(ltft),
                "A ECU está tirando combustível. Suspeitos: bico pingando, sensor A/F, pressão de combustível alta. Pode anteceder P0172.")
        }
        v["toyota_cvt_temp"]?.let { t ->
            if (t >= 110) out += Insight("cvt_hot", Severity.WARNING, "Câmbio CVT quente (${t.toInt()} °C)",
                "Alivie o uso (subidas longas, trânsito pesado). Valor experimental: confirme a calibração do PID.")
        }
        if (milOn) out += Insight("mil", Severity.WARNING, "Luz de injeção acesa", "Abra Diagnóstico para ver o código e a explicação.")

        if (isWarmIdle(v)) for ((key, minDev) in learned) {
            val x = v[key] ?: continue
            val st = baselines[key] ?: BaselineStat(key)
            if (st.n >= 200 && st.std > 0) {
                val z = (x - st.mean) / st.std
                if (abs(z) > 4 && abs(x - st.mean) > minDev) out += Insight("baseline_$key", Severity.INFO,
                    "Fora do normal deste carro: ${Pids.byKey[key]?.name ?: key}",
                    "Agora %.2f; o normal em marcha lenta quente é %.2f ± %.2f.".format(x, st.mean, st.std))
            }
        }
        return out.sortedByDescending { it.severity.ordinal }
    }

    /** Alimenta a linha de base (chamar só com amostras válidas). */
    fun learn(v: Map<String, Double>) {
        if (!isWarmIdle(v)) return
        for (key in learned.keys) {
            val x = v[key] ?: continue
            baselines[key] = (baselines[key] ?: BaselineStat(key)).add(x)
        }
    }
}
