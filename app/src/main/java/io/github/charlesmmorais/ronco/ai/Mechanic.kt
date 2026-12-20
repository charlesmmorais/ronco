package io.github.charlesmmorais.ronco.ai

import io.github.charlesmmorais.ronco.data.*
import io.github.charlesmmorais.ronco.obd.*
import io.github.charlesmmorais.ronco.session.ConnState
import io.github.charlesmmorais.ronco.session.SessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChatMessage(val fromUser: Boolean, val text: String, val toolsUsed: List<String> = emptyList(), val offline: Boolean = false)

/**
 * O “mecânico de bolso”: conversa com o Claude e deixa ele consultar o carro por ferramentas.
 * Sem chave da API (ou sem internet), cai na explicação offline da base de códigos.
 */
class MechanicSession(
    private val settings: Settings,
    private val secrets: SecretStore,
    private val session: SessionManager,
    private val dtcDb: DtcDatabase,
    private val db: RoncoDb,
) {
    private val _messages = MutableStateFlow(listOf(ChatMessage(false, WELCOME)))
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val history = JSONArray()

    val hasApiKey get() = !secrets.apiKey.isNullOrBlank()

    fun reset() {
        _messages.value = listOf(ChatMessage(false, WELCOME))
        while (history.length() > 0) history.remove(0)
    }

    suspend fun ask(question: String) {
        if (_busy.value != null) return
        _messages.value += ChatMessage(true, question)
        val key = secrets.apiKey
        if (key.isNullOrBlank()) {
            _messages.value += ChatMessage(false, offlineAnswer(), offline = true)
            return
        }
        _busy.value = "Pensando"
        try {
            history.put(JSONObject().put("role", "user").put("content", question))
            val client = ClaudeClient(key, settings.current.model)
            val used = mutableListOf<String>()
            var answer = ""
            repeat(8) {
                val resp = client.create(systemPrompt(), history, TOOLS)
                val content = resp.getJSONArray("content")
                history.put(JSONObject().put("role", "assistant").put("content", content))
                val results = JSONArray()
                for (i in 0 until content.length()) {
                    val block = content.getJSONObject(i)
                    when (block.getString("type")) {
                        "text" -> answer += block.getString("text")
                        "tool_use" -> {
                            val name = block.getString("name")
                            used += name
                            _busy.value = TOOL_LABELS[name] ?: "Consultando o carro"
                            val out = runCatching { runTool(name, block.optJSONObject("input") ?: JSONObject()) }
                                .getOrElse { JSONObject().put("erro", it.message) }
                            results.put(
                                JSONObject().put("type", "tool_result").put("tool_use_id", block.getString("id"))
                                    .put("content", out.toString())
                            )
                        }
                    }
                }
                if (resp.optString("stop_reason") != "tool_use") {
                    _messages.value += ChatMessage(false, answer.trim().ifEmpty { "(sem resposta)" }, used.distinct())
                    return
                }
                history.put(JSONObject().put("role", "user").put("content", results))
            }
            _messages.value += ChatMessage(false, answer.trim().ifEmpty { "Não consegui concluir a análise." }, used.distinct())
        } catch (e: Exception) {
            // remove a pergunta pendente do histórico para não quebrar a próxima chamada
            if (history.length() > 0 && history.getJSONObject(history.length() - 1).optString("role") == "user") history.remove(history.length() - 1)
            _messages.value += ChatMessage(false, "Não consegui falar com a IA (${e.message}).\n\n" + offlineAnswer(), offline = true)
        } finally {
            _busy.value = null
        }
    }

    private fun offlineAnswer(): String {
        val d = session.diagnostics.value
        if (d.dtcs.isEmpty() && session.insights.value.isEmpty()) {
            return "Modo offline: sem códigos de falha lidos e sem alertas ativos. " +
                "Para conversar com o mecânico IA, cadastre a chave da API em Ajustes."
        }
        return buildString {
            append("Modo offline (base local):\n")
            for (group in d.dtcs.groupBy { it.code }.values) {
                val dtc = group.first()
                val info = session.describe(dtc)
                append("\n• ${dtc.code} (${group.joinToString("/") { it.kind.label.lowercase() }}): ${info.description}. Gravidade ${info.severityLabel.lowercase()}. ${info.canDrive}")
                if (info.causes.isNotEmpty()) append(" Causas comuns: ${info.causes.joinToString(", ")}.")
                info.brandNote?.let { append(" $it") }
            }
            for (i in session.insights.value) append("\n• ${i.title}: ${i.detail}")
        }
    }

    private fun systemPrompt(): String {
        val p = session.profile
        val conn = when (val s = session.state.value) {
            is ConnState.Connected -> "Conectado ao carro${if (s.simulated) " (SIMULADOR — dados fictícios)" else ""}."
            else -> "Desconectado do carro: as ferramentas de leitura vão falhar; responda com o que tiver e peça para conectar."
        }
        return """
            Você é o mecânico do app Ronco: um mecânico brasileiro experiente, honesto e didático, falando com o dono do carro
            em português do Brasil simples. Data de hoje: ${SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date())}.

            Carro: ${p.displayName}.
            ${p.aiContext}
            Combustível no tanque: ${FuelMix(settings.current.ethanolShare).label}.
            Situação: $conn

            Como trabalhar:
            - Antes de concluir, use as ferramentas para olhar o carro (códigos, freeze frame, dados ao vivo, monitores, histórico).
              Não invente valores: cite os números que leu.
            - Raciocine como no diagnóstico real: do mais provável e barato de verificar para o mais caro. Diga o que o dono pode
              checar sozinho e o que é serviço de oficina, com uma faixa de custo aproximada quando fizer sentido (deixe claro que é estimativa).
            - Segurança primeiro: superaquecimento, luz de injeção piscando, falha de freio/direção ou cheiro de combustível = mande parar
              em local seguro. Nunca sugira gambiarras perigosas nem desligar sistemas de segurança/emissões.
            - O app só lê dados; você não pode apagar códigos. Se fizer sentido apagar, explique que o usuário faz isso na tela Diagnóstico
              e que o código volta se o defeito persistir.
            - Se os dados forem do simulador, diga isso.
            - Respostas curtas e organizadas (o usuário pode estar no celular, na oficina). Use listas curtas quando ajudar.
        """.trimIndent()
    }

    // ---------- ferramentas ----------

    private suspend fun runTool(name: String, input: JSONObject): JSONObject { return when (name) {
        "ler_dados_ao_vivo" -> {
            val keys = input.optJSONArray("chaves")?.let { a -> List(a.length()) { a.getString(it) } }
            val live = session.live.value
            if (live.isEmpty()) JSONObject().put("erro", "Sem dados ao vivo: carro desconectado ou ainda carregando")
            else JSONObject().apply {
                val sel = if (keys.isNullOrEmpty()) live.values else live.values.filter { it.key in keys }
                put("leituras", JSONArray(sel.map { JSONObject().put("chave", it.key).put("nome", it.name).put("valor", "%.2f".format(Locale.US, it.value).toDouble()).put("unidade", it.unit) }))
                put("chaves_disponiveis", JSONArray(live.keys.toList()))
            }
        }
        "ler_codigos_falha" -> {
            val d = session.refreshDiagnostics()
            JSONObject().put("codigos", JSONArray(d.dtcs.map { dtc ->
                val info = session.describe(dtc)
                JSONObject().put("codigo", dtc.code).put("tipo", dtc.kind.label).put("ecu", dtc.ecu)
                    .put("descricao", info.description).put("gravidade_base_local", info.severityLabel)
                    .put("causas_comuns", JSONArray(info.causes)).put("nota_marca", info.brandNote ?: JSONObject.NULL)
            })).put("luz_injecao_acesa", d.monitors?.milOn ?: JSONObject.NULL)
        }
        "ler_freeze_frame" -> {
            val ff = session.diagnostics.value.freezeFrame ?: session.client?.readFreezeFrame()
            if (ff == null) JSONObject().put("resultado", "Sem freeze frame gravado")
            else JSONObject().put("codigo_que_gravou", ff.triggerDtc).put("leituras", JSONArray(ff.readings.map {
                JSONObject().put("nome", it.name).put("valor", "%.2f".format(Locale.US, it.value).toDouble()).put("unidade", it.unit)
            }))
        }
        "ler_monitores" -> {
            val m = session.client?.readMonitors() ?: return JSONObject().put("erro", "Desconectado")
            JSONObject().put("luz_injecao_acesa", m.milOn).put("qtd_codigos", m.dtcCount)
                .put("pronto_para_inspecao", m.readyForInspection)
                .put("monitores", JSONArray(m.monitors.filter { it.supported }.map { JSONObject().put("nome", it.name).put("completo", it.complete) }))
        }
        "info_veiculo" -> {
            val s = session.state.value
            val trips = db.trips().recent(10)
            JSONObject().put("perfil", session.profile.displayName)
                .put("conexao", if (s is ConnState.Connected) JSONObject().put("vin", s.info.vin).put("protocolo", s.info.protocol)
                    .put("ecus", JSONArray(s.info.ecus)).put("adaptador", s.info.elmVersion).put("simulador", s.simulated) else "desconectado")
                .put("alertas_ativos", JSONArray(session.insights.value.map { "${it.severity.label}: ${it.title}" }))
                .put("viagens_recentes", JSONArray(trips.map {
                    JSONObject().put("km", "%.1f".format(Locale.US, it.distanceKm).toDouble()).put("km_por_litro", it.kmPerLiter ?: JSONObject.NULL)
                        .put("etanol_fracao", it.ethanolShare).put("temp_max_motor", it.maxCoolant)
                }))
        }
        "historico_codigos" -> {
            val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
            JSONObject().put("eventos", JSONArray(db.dtcEvents().recent().map {
                JSONObject().put("codigo", it.code).put("tipo", it.kind).put("primeira_vez", fmt.format(Date(it.firstSeen)))
                    .put("ultima_vez", fmt.format(Date(it.lastSeen))).put("apagado_em", it.clearedAt?.let { c -> fmt.format(Date(c)) } ?: JSONObject.NULL)
            }))
        }
        else -> JSONObject().put("erro", "Ferramenta desconhecida")
    } }

    companion object {
        const val WELCOME = "Oi! Sou o mecânico do Ronco. Posso ler os códigos, olhar os sensores ao vivo e explicar o que está acontecendo com o carro. Pergunte, por exemplo: \"por que a luz de injeção acendeu?\""

        val TOOL_LABELS = mapOf(
            "ler_dados_ao_vivo" to "Lendo sensores ao vivo",
            "ler_codigos_falha" to "Lendo códigos de falha",
            "ler_freeze_frame" to "Lendo o freeze frame",
            "ler_monitores" to "Verificando monitores",
            "info_veiculo" to "Consultando o histórico do carro",
            "historico_codigos" to "Consultando o histórico de códigos",
        )

        private fun tool(name: String, description: String, props: JSONObject = JSONObject()) = JSONObject()
            .put("name", name).put("description", description)
            .put("input_schema", JSONObject().put("type", "object").put("properties", props))

        val TOOLS: JSONArray = JSONArray(listOf(
            tool("ler_dados_ao_vivo", "Leituras atuais dos sensores do motor (rotação, temperatura, correções de combustível, sondas, tensão, consumo etc.). Opcionalmente filtre por chaves.",
                JSONObject().put("chaves", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                    .put("description", "Ex.: rpm, coolant_temp, stft_b1, ltft_b1, maf, battery, lambda_b1s1, o2_b1s2_v, toyota_cvt_temp"))),
            tool("ler_codigos_falha", "Lê do carro os códigos de falha confirmados, pendentes e permanentes, com descrição da base local."),
            tool("ler_freeze_frame", "Retrato dos sensores no momento em que o código principal foi gravado."),
            tool("ler_monitores", "Status da luz de injeção e dos monitores de prontidão (emissões/inspeção)."),
            tool("info_veiculo", "Perfil do carro, VIN, protocolo, alertas ativos do app e consumo das viagens recentes."),
            tool("historico_codigos", "Histórico de quando cada código apareceu e foi apagado."),
        ))
    }
}
