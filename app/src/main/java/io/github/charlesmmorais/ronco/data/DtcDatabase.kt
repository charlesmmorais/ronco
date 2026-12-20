package io.github.charlesmmorais.ronco.data

import android.content.Context
import io.github.charlesmmorais.ronco.obd.Dtc
import io.github.charlesmmorais.ronco.obd.VehicleProfile
import org.json.JSONObject

data class DtcInfo(
    val code: String,
    val description: String,
    /** 0 = informativo, 1 = agende revisão, 2 = resolva logo, 3 = não rode / pare. */
    val severity: Int,
    val causes: List<String>,
    val known: Boolean,
    val brandNote: String? = null,
) {
    val canDrive: String get() = when (severity) {
        0 -> "Pode rodar normalmente. Resolva quando for conveniente."
        1 -> "Pode rodar. Agende uma revisão nas próximas semanas."
        2 -> "Pode rodar com cuidado, mas resolva logo: o problema pode piorar ou aumentar o consumo."
        else -> "Evite rodar. Se a luz de injeção estiver piscando, reduza a velocidade e pare assim que for seguro."
    }
    val severityLabel: String get() = listOf("Baixa", "Moderada", "Alta", "Crítica")[severity.coerceIn(0, 3)]
}

/** Base offline de códigos em português, com descrição genérica por faixa para os desconhecidos. */
class DtcDatabase(context: Context) {
    private val map: Map<String, DtcInfo> by lazy {
        val json = JSONObject(context.assets.open("dtc_ptbr.json").bufferedReader().readText())
        json.keys().asSequence().associateWith { code ->
            val o = json.getJSONObject(code)
            val arr = o.getJSONArray("c")
            DtcInfo(code, o.getString("d"), o.getInt("s"), List(arr.length()) { arr.getString(it) }, true)
        }
    }

    fun lookup(code: String, profile: VehicleProfile? = null): DtcInfo {
        val note = profile?.dtcNotes?.get(code)
        map[code]?.let { return it.copy(brandNote = note) }
        return DtcInfo(code, genericDescription(code), if (code.startsWith("P03")) 3 else 1, emptyList(), false, note)
    }

    fun lookup(dtc: Dtc, profile: VehicleProfile?) = lookup(dtc.code, profile)

    private fun genericDescription(code: String): String {
        val manuf = code.length == 5 && (code[1] == '1' || (code[0] == 'P' && code[1] == '3'))
        val area = when (code[0]) {
            'P' -> when (code.substring(1, 3)) {
                "00", "01", "02" -> "Medição de ar e combustível"
                "03" -> "Ignição / falhas de combustão"
                "04" -> "Controles auxiliares de emissões"
                "05" -> "Velocidade, marcha lenta e entradas auxiliares"
                "06" -> "Computador (ECU) e saídas"
                "07", "08", "09" -> "Transmissão"
                "0A" -> "Sistema híbrido"
                else -> "Motor e transmissão"
            }
            'C' -> "Chassi (freios, ABS, direção, suspensão)"
            'B' -> "Carroceria (airbag, conforto, iluminação)"
            else -> "Rede de comunicação entre módulos"
        }
        return if (manuf) "Código específico do fabricante — área: $area" else "Área: $area"
    }
}
