package io.github.charlesmmorais.ronco.obd

import kotlin.math.max

/**
 * Combustível brasileiro: gasolina C (E30, com 30% de etanol anidro) e etanol hidratado (EHC).
 * [ethanolShare] é a fração em volume de etanol hidratado no tanque (0 = só gasolina, 1 = só etanol).
 */
data class FuelMix(val ethanolShare: Double) {
    init { require(ethanolShare in 0.0..1.0) }
    private val gasMassPerL = (1 - ethanolShare) * GASOLINE_C_DENSITY
    private val ethMassPerL = ethanolShare * ETHANOL_HYDRATED_DENSITY
    /** Densidade da mistura em g/L. */
    val densityGPerL: Double = (gasMassPerL + ethMassPerL) * 1000
    /** Razão ar/combustível estequiométrica, ponderada pela massa. */
    val stoichAfr: Double = (gasMassPerL * GASOLINE_C_AFR + ethMassPerL * ETHANOL_HYDRATED_AFR) / (gasMassPerL + ethMassPerL)
    val label: String get() = when {
        ethanolShare <= 0.01 -> "Gasolina"
        ethanolShare >= 0.99 -> "Etanol"
        else -> "Mistura (${(ethanolShare * 100).toInt()}% etanol)"
    }

    companion object {
        const val GASOLINE_C_AFR = 12.9          // E30
        const val ETHANOL_HYDRATED_AFR = 8.4     // ~7% de água
        const val GASOLINE_C_DENSITY = 0.755     // kg/L
        const val ETHANOL_HYDRATED_DENSITY = 0.809
        val GASOLINE = FuelMix(0.0)
        val ETHANOL = FuelMix(1.0)

        /** Mistura resultante de abastecer [addedLiters] de [added] sobre [remainingLiters] de [current]. */
        fun afterFill(current: FuelMix, remainingLiters: Double, added: FuelMix, addedLiters: Double): FuelMix {
            val total = remainingLiters + addedLiters
            if (total <= 0) return added
            return FuelMix(((current.ethanolShare * remainingLiters) + (added.ethanolShare * addedLiters)) / total)
        }
    }
}

object FuelCalculator {
    /**
     * Estima o consumo instantâneo em L/h, na melhor fonte disponível:
     * 1) PID 5E (consumo informado pela ECU); 2) MAF; 3) MAP + IAT + rotação (speed-density).
     */
    fun litersPerHour(
        live: Map<String, Double>,
        mix: FuelMix,
        displacementL: Double?,
        volumetricEfficiency: Double,
    ): Double? {
        live["fuel_rate"]?.let { return it }
        val phi = live["cmd_equiv_ratio"]?.takeIf { it in 0.5..1.5 } ?: 1.0
        val maf = live["maf"] ?: run {
            val rpm = live["rpm"] ?: return null
            val map = live["map"] ?: return null
            val iat = live["intake_temp"] ?: return null
            val disp = displacementL ?: return null
            val airDensityGPerL = map * 1000 / (287.05 * (iat + 273.15)) // kg/m³ == g/L
            rpm / 120.0 * disp * volumetricEfficiency * airDensityGPerL
        }
        if (live["rpm"] == 0.0) return 0.0
        val fuelGPerS = maf * phi / mix.stoichAfr
        return fuelGPerS * 3600 / mix.densityGPerL
    }

    fun kmPerLiter(speedKmh: Double, lph: Double): Double? =
        if (lph <= 0.05 || speedKmh < 3) null else speedKmh / lph
}

/** Acumula uma viagem a partir das leituras periódicas. */
class TripAccumulator(val startedAt: Long) {
    var distanceKm = 0.0; private set
    var fuelLiters = 0.0; private set
    var idleSeconds = 0.0; private set
    var movingSeconds = 0.0; private set
    var maxSpeed = 0.0; private set
    var maxCoolant = 0.0; private set
    private var lastT: Long? = null

    fun update(t: Long, speedKmh: Double?, lph: Double?, coolant: Double?) {
        val prev = lastT
        lastT = t
        if (prev == null) return
        val dt = ((t - prev) / 1000.0).coerceIn(0.0, 10.0) // ignora buracos longos
        val v = speedKmh ?: 0.0
        distanceKm += v * dt / 3600
        fuelLiters += (lph ?: 0.0) * dt / 3600
        if (v < 2) idleSeconds += dt else movingSeconds += dt
        maxSpeed = max(maxSpeed, v)
        coolant?.let { maxCoolant = max(maxCoolant, it) }
    }

    val kmPerLiter: Double? get() = if (fuelLiters > 0.05 && distanceKm > 0.2) distanceKm / fuelLiters else null
    val averageSpeed: Double get() = if (movingSeconds > 0) distanceKm / (movingSeconds / 3600) else 0.0
}

/** “Etanol ou gasolina?” — usa o km/L medido do próprio carro quando existir. */
object FuelAdvisor {
    data class Verdict(val best: String, val costPerKmGasoline: Double, val costPerKmEthanol: Double, val ratio: Double, val usedMeasured: Boolean)

    fun compare(gasPrice: Double, ethanolPrice: Double, kmlGasoline: Double?, kmlEthanol: Double?): Verdict {
        val measured = kmlGasoline != null && kmlEthanol != null
        val kg = kmlGasoline ?: 13.0
        val ke = kmlEthanol ?: (kg * 0.70)
        val cg = gasPrice / kg
        val ce = ethanolPrice / ke
        return Verdict(if (ce < cg) "Etanol" else "Gasolina", cg, ce, ethanolPrice / gasPrice, measured)
    }
}
