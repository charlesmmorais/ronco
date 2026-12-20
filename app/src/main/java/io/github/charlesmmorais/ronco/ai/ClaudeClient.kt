package io.github.charlesmmorais.ronco.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Cliente mínimo da Messages API da Anthropic, com suporte a tool use. */
class ClaudeClient(private val apiKey: String, private val model: String) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun create(system: String, messages: JSONArray, tools: JSONArray, maxTokens: Int = 1500): JSONObject =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", maxTokens)
                .put("system", system)
                .put("messages", messages)
                .put("tools", tools)
            val req = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text.take(200))
                    throw IllegalStateException(
                        when (resp.code) {
                            401 -> "Chave da API inválida. Confira em Ajustes."
                            429 -> "Limite de uso da API atingido. Tente em instantes."
                            529, 503 -> "Serviço da IA sobrecarregado. Tente de novo."
                            else -> "Erro ${resp.code} da IA: $msg"
                        }
                    )
                }
                JSONObject(text)
            }
        }
}
