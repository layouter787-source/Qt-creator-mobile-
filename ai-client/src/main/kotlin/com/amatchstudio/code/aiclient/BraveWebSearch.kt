package com.amatchstudio.code.aiclient

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Provider-independent web search adapter for chat models that do not expose a native
 * search tool. The API key belongs to the Brave Search service, not to the chat provider.
 */
class BraveWebSearch(private val transport: HttpTransport = JavaHttpTransport()) {
    fun search(apiKey: String, query: String, language: String = "pt"): WebSearchResult {
        val key = apiKey.trim()
        val cleanQuery = query.trim()
        if (key.isBlank()) throw AiException("Configura uma chave do serviço Brave Search nas opções de Pesquisa Web.")
        if (cleanQuery.isBlank()) throw AiException("Escreve o que o agente deve pesquisar.")
        if (cleanQuery.length > 600) throw AiException("A pesquisa excede o limite de 600 caracteres.")

        val encodedQuery = URLEncoder.encode(cleanQuery, Charsets.UTF_8.name())
        val url = "https://api.search.brave.com/res/v1/web/search?q=$encodedQuery&country=ALL&search_lang=$language&count=8"
        val result = transport.send(
            method = "GET",
            url = url,
            headers = mapOf(
                "Accept" to "application/json",
                "X-Subscription-Token" to key,
            ),
            body = null,
            onLine = null,
            shouldStop = { false },
        )
        if (result.status !in 200..299) {
            throw AiException("Brave Search falhou: HTTP ${result.status} ${result.body.take(240)}", result.status)
        }

        val root = try {
            JSONObject(result.body)
        } catch (_: Exception) {
            throw AiException("O serviço Brave Search devolveu JSON inválido.")
        }
        val results = root.optJSONObject("web")?.optJSONArray("results")
        val citations = linkedMapOf<String, WebSearchCitation>()
        val snippets = mutableListOf<String>()
        if (results != null) {
            for (i in 0 until minOf(results.length(), 8)) {
                val item = results.optJSONObject(i) ?: continue
                val urlValue = item.optString("url").trim()
                if (!(urlValue.startsWith("https://") || urlValue.startsWith("http://"))) continue
                val title = item.optString("title").trim().ifBlank { urlValue }
                val description = item.optString("description").trim()
                val pageAge = item.optString("page_age").trim()
                citations[urlValue] = WebSearchCitation(title, urlValue)
                snippets += buildString {
                    append("${snippets.size + 1}. ").append(title)
                    append("\nURL: ").append(urlValue)
                    if (pageAge.isNotBlank()) append("\nData da página: ").append(pageAge)
                    if (description.isNotBlank()) append("\nResumo: ").append(description)
                }
            }
        }
        if (snippets.isEmpty()) throw AiException("Brave Search não devolveu resultados utilizáveis para esta pesquisa.")
        return WebSearchResult(
            text = "Resultados de pesquisa na Web para: $cleanQuery\n\n" +
                snippets.joinToString("\n\n") +
                "\n\nUsa os resultados como fontes, compara datas e distingue a data de publicação da data do acontecimento.",
            citations = citations.values.toList(),
        )
    }
}
