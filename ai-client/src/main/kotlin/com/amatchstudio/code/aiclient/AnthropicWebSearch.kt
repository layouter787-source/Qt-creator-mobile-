package com.amatchstudio.code.aiclient

import org.json.JSONArray
import org.json.JSONObject

/**
 * Native Anthropic Messages API web-search server tool. It returns Claude's answer and
 * the source URLs returned by Anthropic, without routing the user's chat through OpenAI.
 */
class AnthropicWebSearch(private val transport: HttpTransport = JavaHttpTransport()) {
    fun search(config: ProviderConfig, query: String): WebSearchResult {
        if (config.format != ApiFormat.ANTHROPIC) {
            throw AiException("A pesquisa nativa Anthropic requer um provedor configurado com o protocolo Anthropic.")
        }
        if (config.apiKey.isBlank()) throw AiException("A chave API Anthropic não está configurada.")
        if (config.model.isBlank()) throw AiException("Escolhe um modelo Anthropic antes de pesquisar.")
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) throw AiException("Escreve o que o agente deve pesquisar.")

        val base = normalizeBase(config.baseUrl)
        val endpoint = runCatching { java.net.URL(base) }.getOrElse {
            throw AiException("URL base Anthropic inválida.")
        }
        if (!endpoint.protocol.equals("https", ignoreCase = true) ||
            !endpoint.host.equals("api.anthropic.com", ignoreCase = true)
        ) {
            throw AiException(
                "A pesquisa nativa Anthropic só envia a chave para https://api.anthropic.com. " +
                    "Para gateways compatíveis, configura uma chave Brave Search separada.",
            )
        }
        val request = JSONObject()
            .put("model", config.model)
            .put("max_tokens", 4096)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put(
                            "content",
                            "Pesquisa na Web esta questão e responde em português. Compara fontes recentes, " +
                                "verifica a data de publicação e a data do acontecimento, e indica incertezas: $cleanQuery",
                        ),
                ),
            )
            .put(
                "tools",
                JSONArray().put(
                    JSONObject()
                        .put("type", "web_search_20250305")
                        .put("name", "web_search")
                        .put("max_uses", 5),
                ),
            )

        val response = transport.send(
            method = "POST",
            url = "$base/messages",
            headers = mapOf(
                "x-api-key" to config.apiKey.trim(),
                "anthropic-version" to "2023-06-01",
                "content-type" to "application/json",
                "accept" to "application/json",
            ),
            body = request.toString(),
            onLine = null,
            shouldStop = { false },
        )
        if (response.status !in 200..299) {
            throw AiException("Pesquisa Web Anthropic falhou: HTTP ${response.status} ${response.body.take(240)}", response.status)
        }

        val root = try {
            JSONObject(response.body)
        } catch (_: Exception) {
            throw AiException("A API Anthropic devolveu JSON inválido na pesquisa Web.")
        }
        val content = root.optJSONArray("content") ?: JSONArray()
        val answer = StringBuilder()
        val citations = linkedMapOf<String, WebSearchCitation>()

        fun addCitation(item: JSONObject) {
            val url = item.optString("url").trim()
            if (!(url.startsWith("https://") || url.startsWith("http://"))) return
            val title = item.optString("title").trim().ifBlank { url }
            citations.putIfAbsent(url, WebSearchCitation(title, url))
        }

        fun parseCitationArray(array: JSONArray?) {
            if (array == null) return
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                addCitation(item)
            }
        }

        for (index in 0 until content.length()) {
            val block = content.optJSONObject(index) ?: continue
            when (block.optString("type")) {
                "text" -> {
                    val value = block.optString("text").trim()
                    if (value.isNotBlank()) answer.append(value).append('\n')
                    parseCitationArray(block.optJSONArray("citations"))
                }
                "web_search_tool_result" -> {
                    val resultContent = block.optJSONArray("content") ?: JSONArray()
                    for (resultIndex in 0 until resultContent.length()) {
                        resultContent.optJSONObject(resultIndex)?.let(::addCitation)
                    }
                }
            }
        }

        val sourceList = citations.values.toList()
        val text = answer.toString().trim().ifBlank {
            sourceList.joinToString("\n") { "- ${it.title}: ${it.url}" }
        }
        if (text.isBlank() || sourceList.isEmpty()) {
            throw AiException("Anthropic não devolveu resposta de pesquisa com fontes verificáveis. Confirma se o modelo suporta web_search.")
        }
        return WebSearchResult(text, sourceList)
    }
}
