package io.github.charlesmmorais.ronco.obd

enum class DtcKind(val label: String) {
    STORED("Confirmado"), PENDING("Pendente"), PERMANENT("Permanente")
}

data class Dtc(val code: String, val kind: DtcKind, val ecu: String) {
    /** P = motor/câmbio, C = chassi, B = carroceria, U = rede. */
    val system: String get() = when (code[0]) {
        'P' -> "Motor e transmissão"; 'C' -> "Chassi"; 'B' -> "Carroceria"; else -> "Rede de comunicação"
    }
    /** Códigos com segundo dígito 1 ou 3 (P1xxx/P3xxx) são específicos do fabricante. */
    val manufacturerSpecific: Boolean get() = code[1] == '1' || (code[0] == 'P' && code[1] == '3' && code[2] >= '4')
}

object DtcDecoder {
    private val letters = charArrayOf('P', 'C', 'B', 'U')

    fun decode(a: Int, b: Int): String? {
        if (a == 0 && b == 0) return null
        val letter = letters[(a shr 6) and 0x03]
        val d1 = (a shr 4) and 0x03
        return "%c%d%X%02X".format(letter, d1, a and 0x0F, b)
    }

    /**
     * Decodifica a resposta dos modos 03/07/0A. No CAN o primeiro byte depois do serviço é a
     * contagem de códigos; nos protocolos antigos não existe.
     */
    fun parseList(data: IntArray, isCan: Boolean): List<String> {
        val start = if (isCan) 2 else 1
        val out = mutableListOf<String>()
        var i = start
        while (i + 1 < data.size) {
            decode(data[i], data[i + 1])?.let { out += it }
            i += 2
        }
        return out.distinct()
    }
}
