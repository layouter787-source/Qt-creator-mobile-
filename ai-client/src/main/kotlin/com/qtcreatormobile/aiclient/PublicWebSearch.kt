package com.qtcreatormobile.aiclient

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset

/**
 * Pesquisa e leitura pública da Web sem depender do endpoint de pesquisa de um fornecedor de IA.
 * Usa DuckDuckGo HTML e lê páginas HTTP(S) públicas; não envia chaves de IA a motores de pesquisa.
 */
class PublicWebSearch {
    fun search(query: String): WebSearchResult {
        val clean = query.trim()
        if (clean.isBlank()) throw AiException("Escreve o que o agente deve pesquisar.")
        require(clean.length <= 1000) { "A pesquisa excede 1000 caracteres." }
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(clean, "UTF-8")
        val html = request(url, 1_200_000)
        val titlePattern = Regex("(?is)<a[^>]*class=[\"'][^\\"']*result__a[^\\"']*[\"'][^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")
        val snippetPattern = Regex("(?is)<a[^>]*class=[\"'][^\\"']*result__snippet[^\\"']*[\"'][^>]*>(.*?)</a>|<div[^>]*class=[\"'][^\\"']*result__snippet[^\\"']*[\"'][^>]*>(.*?)</div>")
        val snippets = snippetPattern.findAll(html).map { decodeHtml(it.groupValues.drop(1).firstOrNull { v -> v.isNotBlank() }.orEmpty()) }.toList()
        val citations = titlePattern.findAll(html).take(8).mapIndexedNotNull { index, match ->
            val href = decodeRedirect(decodeHtml(match.groupValues[1]))
            val title = decodeHtml(match.groupValues[2]).replace(Regex("<[^>]+>"), " ").trim()
            if (!href.startsWith("https://") && !href.startsWith("http://")) return@mapIndexedNotNull null
            if (title.isBlank()) return@mapIndexedNotNull null
            WebSearchCitation(title, href)
        }.toList()
        if (citations.isEmpty()) throw AiException("O motor de pesquisa não devolveu resultados utilizáveis. Tenta reformular a pesquisa.")
        val text = buildString {
            appendLine("Resultados públicos encontrados na Web para: $clean")
            citations.forEachIndexed { index, citation ->
                appendLine()
                appendLine("${index + 1}. ${citation.title}")
                appendLine(citation.url)
                snippets.getOrNull(index)?.takeIf { it.isNotBlank() }?.let { appendLine(it.take(700)) }
            }
            appendLine()
            append("Os resultados são pistas para investigação; abre e confirma as páginas antes de tratar uma afirmação como verificada.")
        }
        return WebSearchResult(text, citations)
    }

    fun openPage(rawUrl: String): String {
        val clean = rawUrl.trim()
        val url = URL(clean)
        require(url.protocol == "https" || url.protocol == "http") { "Só são permitidos endereços HTTP ou HTTPS." }
        val html = request(clean, 1_500_000)
        val contentType = lastContentType
        if (contentType.isNotBlank() && !(contentType.contains("text/html") || contentType.contains("text/plain") || contentType.contains("application/xhtml"))) {
            throw AiException("O endereço não devolveu uma página HTML ou texto legível (${contentType.take(80)}).")
        }
        val plain = html
            .replace(Regex("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?is)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .let(::decodeHtml)
            .replace(Regex("[\\t\\x0B\\f\\r ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .trim()
        if (plain.isBlank()) throw AiException("A página não contém texto legível.")
        return plain.take(12_000)
    }

    @Volatile private var lastContentType: String = ""

    private fun request(rawUrl: String, maxBytes: Int): String {
        val url = URL(rawUrl)
        require(url.protocol == "https" || url.protocol == "http") { "Só são permitidos endereços HTTP ou HTTPS." }
        val host = url.host.lowercase()
        require(host.isNotBlank() && host != "localhost" && !host.endsWith(".local")) { "Endereço local não permitido." }
        val address = InetAddress.getByName(host)
        require(!address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress &&
            !address.isSiteLocalAddress && !address.isMulticastAddress) { "Endereços de rede privada não são permitidos." }

        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 18_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AMATCH-Studio-Code-WebResearch/1.0")
            setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain,application/rss+xml;q=0.9,*/*;q=0.2")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw AiException("Acesso Web falhou: HTTP $status.")
            lastContentType = connection.contentType.orEmpty()
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maxBytes) throw AiException("A página excede o limite de leitura.")
                    output.write(buffer, 0, count)
                }
            }
            val charsetName = Regex("(?i)charset=([a-z0-9._-]+)").find(connection.contentType.orEmpty())?.groupValues?.get(1)
            val charset = runCatching { Charset.forName(charsetName ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
            return output.toString(charset.name())
        } finally {
            connection.disconnect()
        }
    }

    private fun decodeRedirect(raw: String): String {
        val marker = "uddg="
        val index = raw.indexOf(marker)
        if (index < 0) return raw
        val encoded = raw.substring(index + marker.length).substringBefore('&')
        return runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(raw)
    }

    private fun decodeHtml(value: String): String = value
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { match -> match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: " " }
}
