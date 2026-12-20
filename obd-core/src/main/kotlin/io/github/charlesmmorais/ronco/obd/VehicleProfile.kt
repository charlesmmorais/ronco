package io.github.charlesmmorais.ronco.obd

/**
 * PID fora do padrão OBD2 (modos 21/22 dos fabricantes) ou criado pelo usuário.
 * A resposta esperada é [serviço + 0x40] + eco do pedido + bytes de dados; a fórmula enxerga
 * os bytes de dados a partir de A.
 */
data class ExtendedPid(
    val key: String,
    val name: String,
    val unit: String,
    /** Cabeçalho CAN do pedido (ex.: "7E1" = câmbio na Toyota). Nulo = broadcast padrão. */
    val header: String?,
    /** Pedido em hexadecimal (ex.: "2182" ou "221674"). */
    val command: String,
    val formula: String,
    val min: Double = 0.0,
    val max: Double = 150.0,
    val experimental: Boolean = true,
    val note: String = "",
) {
    init {
        require(command.length >= 4 && command.length % 2 == 0 && command.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) {
            "Pedido deve ser hexadecimal com pelo menos 2 bytes"
        }
        require(command.substring(0, 2).uppercase() in ALLOWED_SERVICES) {
            "Por segurança só são permitidos os serviços de leitura ${ALLOWED_SERVICES.joinToString()}"
        }
    }
    val service: Int get() = command.substring(0, 2).toInt(16)
    val echoLength: Int get() = command.length / 2

    companion object {
        /** Somente leitura: 01, 02, 09 (OBD), 21, 22 (leitura por identificador do fabricante). */
        val ALLOWED_SERVICES = setOf("01", "02", "09", "21", "22")
    }
}

/**
 * Tudo o que é específico de uma marca/modelo fica aqui. O núcleo é genérico: um perfil novo
 * (VW, GM, Fiat, Honda…) é só mais uma implementação.
 */
interface VehicleProfile {
    val id: String
    val displayName: String
    /** Protocolo preferido no ATSP ('0' = automático). */
    val preferredProtocol: Char
    val displacementLiters: Double?
    val volumetricEfficiency: Double
    val tankLiters: Double?
    val flex: Boolean
    val extendedPids: List<ExtendedPid>
    /** Descrições específicas da marca (ex.: códigos P1xxx da Toyota). */
    val dtcNotes: Map<String, String>
    /** Dicas que a IA recebe como contexto sobre este carro. */
    val aiContext: String
    /** Pontua o quanto o VIN combina com este perfil (0 = nada). */
    fun vinScore(vin: String): Int
}

object GenericProfile : VehicleProfile {
    override val id = "generic"
    override val displayName = "Carro OBD2 genérico"
    override val preferredProtocol = '0'
    override val displacementLiters: Double? = null
    override val volumetricEfficiency = 0.85
    override val tankLiters: Double? = null
    override val flex = true
    override val extendedPids = emptyList<ExtendedPid>()
    override val dtcNotes = emptyMap<String, String>()
    override val aiContext = "Veículo OBD2 genérico; marca e motor desconhecidos. Pergunte ao usuário se precisar."
    override fun vinScore(vin: String) = 1
}

object ToyotaYaris13 : VehicleProfile {
    override val id = "toyota-yaris-13-2019"
    override val displayName = "Toyota Yaris XL 1.3 (2019/2020)"
    override val preferredProtocol = '6' // ISO 15765-4 CAN 11 bit 500 kbps
    override val displacementLiters = 1.329
    override val volumetricEfficiency = 0.88
    override val tankLiters = 42.0
    override val flex = true
    override val extendedPids = listOf(
        ExtendedPid(
            key = "toyota_cvt_temp", name = "Fluido do CVT (experimental)", unit = "°C",
            header = "7E1", command = "2182", formula = "A-40", min = -40.0, max = 140.0,
            note = "PID estendido Toyota para o módulo do câmbio (7E1). Valide: com o carro frio, " +
                "o valor deve ficar perto da temperatura ambiente. Se não bater, ajuste a fórmula em Laboratório."
        ),
    )
    override val dtcNotes = mapOf(
        "P0171" to "Na Toyota, P0171 costuma vir de entrada falsa de ar após o sensor MAF, MAF sujo ou bico injetor; pode ter sido gravado com etanol de má qualidade.",
        "P2195" to "Toyota usa sensor A/F (banda larga) antes do catalisador; P2195/P2196 indicam leitura travada pobre/rica.",
        "P0A0F" to "Específico de híbridos Toyota; não se aplica ao Yaris 1.3 a combustão.",
    )
    override val aiContext = """
        Toyota Yaris XL 1.3 16V flex (fabricado em Sorocaba-SP), anos 2019/2020, câmbio CVT (ou manual de 6 marchas),
        injeção multiponto, sensor A/F (banda larga) antes do catalisador e sonda convencional depois.
        Protocolo CAN 11 bit 500 kbps; motor responde em 7E8 e câmbio em 7E9.
        Carro flex: considere a mistura de etanol ao interpretar correções de combustível.
    """.trimIndent()
    override fun vinScore(vin: String): Int = when {
        vin.startsWith("9BR") -> 10   // Toyota do Brasil
        vin.startsWith("JT") || vin.startsWith("MR") -> 3
        else -> 0
    }
}

object VehicleProfiles {
    val all: List<VehicleProfile> = listOf(ToyotaYaris13, GenericProfile)
    fun byId(id: String?): VehicleProfile = all.firstOrNull { it.id == id } ?: GenericProfile
    fun suggest(vin: String?): VehicleProfile =
        if (vin.isNullOrBlank()) GenericProfile else all.maxBy { it.vinScore(vin) }.takeIf { it.vinScore(vin) > 1 } ?: GenericProfile
}
