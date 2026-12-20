package io.github.charlesmmorais.ronco.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Prefs(
    val adapterAddress: String? = null,
    val adapterName: String? = null,
    val simulator: Boolean = false,
    val profileId: String = "toyota-yaris-13-2019",
    val ethanolShare: Double = 0.0,
    val gasPrice: Double = 6.29,
    val ethanolPrice: Double = 4.29,
    val voiceAlerts: Boolean = true,
    val drivingMode: Boolean = true,
    val model: String = "claude-sonnet-5-5",
)

/** Preferências simples (SharedPreferences) expostas como StateFlow. */
class Settings(context: Context) {
    private val sp = context.getSharedPreferences("ronco", Context.MODE_PRIVATE)
    private val _prefs = MutableStateFlow(load())
    val prefs: StateFlow<Prefs> = _prefs.asStateFlow()
    val current get() = _prefs.value

    private fun load() = Prefs(
        adapterAddress = sp.getString("adapterAddress", null),
        adapterName = sp.getString("adapterName", null),
        simulator = sp.getBoolean("simulator", false),
        profileId = sp.getString("profileId", "toyota-yaris-13-2019")!!,
        ethanolShare = sp.getFloat("ethanolShare", 0f).toDouble(),
        gasPrice = sp.getFloat("gasPrice", 6.29f).toDouble(),
        ethanolPrice = sp.getFloat("ethanolPrice", 4.29f).toDouble(),
        voiceAlerts = sp.getBoolean("voiceAlerts", true),
        drivingMode = sp.getBoolean("drivingMode", true),
        model = sp.getString("model", "claude-sonnet-5-5")!!,
    )

    fun update(block: (Prefs) -> Prefs) {
        val p = block(_prefs.value)
        sp.edit()
            .putString("adapterAddress", p.adapterAddress)
            .putString("adapterName", p.adapterName)
            .putBoolean("simulator", p.simulator)
            .putString("profileId", p.profileId)
            .putFloat("ethanolShare", p.ethanolShare.toFloat())
            .putFloat("gasPrice", p.gasPrice.toFloat())
            .putFloat("ethanolPrice", p.ethanolPrice.toFloat())
            .putBoolean("voiceAlerts", p.voiceAlerts)
            .putBoolean("drivingMode", p.drivingMode)
            .putString("model", p.model)
            .apply()
        _prefs.value = p
    }
}
