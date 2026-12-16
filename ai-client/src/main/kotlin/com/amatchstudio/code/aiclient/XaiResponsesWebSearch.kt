package com.amatchstudio.code.aiclient

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * Pesquisa nativa xAI Responses API. A chave só pode ser enviada ao host oficial
 * api.x.ai; endpoints compatíveis de terceiros usam o adaptador externo Brave.
 */
class XaiResponsesWebSearch(
    private val transport: HttpTransport = JavaHttpTransport(),
) {
    fun search(config: ProviderConfig, query: String): WebSearchResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) throw AiException("Escreve o que o agente deve pesquisar.")
        if (config.format != ApiFormat.OPENAI_COMPATIBLE || config.apiKey.isBlank()) {
            throw AiException("Pesquisa nativa xAI exige um provedor OpenAI-compatible com chave API.")
        }
        if (config.model.isBlank()) throw AiException("Escolhe um modelo antes de pesquisar.")

        val base = normalizeBase(config.baseUrl)
        val endpoint = runCatching { URL(base) }.getOrElse {
            throw AiException("URL base xAI inválida.")
        }
        if (!endpoint.protocol.equals("https", ignoreCase = true) ||
            !endpoint.host.equals("api.x.ai", ignoreCase = true)
        ) {
            throw AiException("A pesquisa nativa xAI só envia a chave para https://api.x.ai.")
        }

        val request = JSONObject()
            .put("model", config.model)
            .put(
                "input",
                "Pesquisa na Web a seguinte questão. Compara fontes recentes, verifica datas e responde em português: $cleanQuery",
            )
            .put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
            .put("tool_choice", "required")

        val response = transport.send(
            method = "POST",
            url = "$base/responses",
            headers = mapOf(
                "Authorization" to "Bearer ${config.apiKey.trim()}",
                "Content-Type" to "application/json",
                "Accept" to "application/json",
            ),
            body = request.toString(),
            onLine = null,
            shouldStop = { false },
        )
        if (response.status !in 200..299) {
            throw AiException("Pesquisa xAI falhou: HTTP ${response.status} ${response.body.take(240)}", response.status)
        }

        val root = try {
            JSONObject(response.body)
        } catch (_: Exception) {
            throw AiException("A resposta da pesquisa xAI não é JSON válido.")
        }
        val output = root.optJSONArray("output") ?: JSONArray()
        val text = StringBuilder()
        val citations = linkedMapOf<String, WebSearchCitation>()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text" || part.has("text")) {
                    val value = part.optString("text")
                    if (value.isNotBlank()) text.append(value).append('\n')
                }
                val annotations = part.optJSONArray("annotations") ?: continue
                for (k in 0 until annotations.length()) {
                    val annotation = annotations.optJSONObject(k) ?: continue
                    if (annotation.optString("type") != "url_citation") continue
                    val url = annotation.optString("url").trim()
                    if (!url.startsWith("https://")) continue
                    val title = annotation.optString("title").ifBlank { URL(url).host }
                    citations[url] = WebSearchCitation(title, url)
                }
            }
        }

        val answer = text.toString().trim().ifBlank { root.optString("output_text").trim() }
        if (answer.isBlank()) throw AiException("A pesquisa xAI não devolveu texto legível.")
        return WebSearchResult(answer, citations.values.toList())
    }
}
