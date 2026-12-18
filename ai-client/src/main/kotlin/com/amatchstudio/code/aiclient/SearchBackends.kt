package com.amatchstudio.code.aiclient

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

/** Interpreta a pagina de resultados `html.duckduckgo.com/html` (puro, testado). */
object DuckDuckGoHtml {
    private val anchor = Regex("(?is)<a\\b([^>]*)>(.*?)</a>")
    private val classAttr = Regex("(?i)class\\s*=\\s*\"([^\"]*)\"")
    private val hrefAttr = Regex("(?i)href\\s*=\\s*\"([^\"]*)\"")

    private fun clean(html: String): String =
        HtmlText.decodeEntities(html.replace(Regex("(?s)<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()

    /** Resolve o link de redirecionamento do DuckDuckGo (`uddg=`) para a URL real; descarta anuncios. */
    fun unwrap(rawHref: String): String? {
        var href = HtmlText.decodeEntities(rawHref).trim()
        if (href.startsWith("//")) href = "https:$href"
        val target = if ("uddg=" in href) {
            val value = href.substringAfter("uddg=").substringBefore('&')
            try {
                URLDecoder.decode(value, "UTF-8")
            } catch (_: Exception) {
                return null
            }
        } else {
            href
        }
        if (!(target.startsWith("https://") || target.startsWith("http://"))) return null
        if (DeepSearchText.domain(target).endsWith("duckduckgo.com")) return null
        return target
    }

    fun parse(html: String): List<SearchHit> {
        val titles = ArrayList<Pair<String, String>>()
        val snippets = ArrayList<String>()
        for (match in anchor.findAll(html)) {
            val attrs = match.groupValues[1]
            val classes = classAttr.find(attrs)?.groupValues?.get(1).orEmpty().split(' ')
            when {
                "result__a" in classes -> {
                    val href = hrefAttr.find(attrs)?.groupValues?.get(1) ?: continue
                    titles += href to clean(match.groupValues[2])
                }
                "result__snippet" in classes -> snippets += clean(match.groupValues[2])
            }
        }
        return titles.mapIndexedNotNull { index, (href, title) ->
            val url = unwrap(href) ?: return@mapIndexedNotNull null
            SearchHit(title.ifBlank { url }, url, snippets.getOrNull(index).orEmpty())
        }
    }
}

/** Busca sem chave de API (DuckDuckGo, versao HTML). Pode ser limitada por CAPTCHA; use como reserva. */
class DuckDuckGoHtmlSearch(private val transport: HttpTransport = JavaHttpTransport()) : SearchBackend {
    override fun search(query: String): List<SearchHit> {
        val clean = query.trim()
        if (clean.isEmpty()) throw AiException("Consulta vazia.")
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(clean, "UTF-8")
        val result = transport.send(
            "GET", url,
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AMATCH-Studio-Code-DeepSearch",
                "Accept" to "text/html",
                "Accept-Language" to "pt,en;q=0.8",
            ),
            null, null, { false },
        )
        if (result.status == 202 || result.status == 403 || result.status == 429) {
            throw AiException("DuckDuckGo limitou esta pesquisa (HTTP ${result.status}). Configura a chave do Brave Search para mais estabilidade.", result.status)
        }
        if (result.status !in 200..299) throw AiException("DuckDuckGo falhou: HTTP ${result.status}", result.status)
        val hits = DuckDuckGoHtml.parse(result.body).take(8)
        if (hits.isEmpty()) throw AiException("DuckDuckGo nao devolveu resultados para esta pesquisa.")
        return hits
    }
}

/** Busca com a API do Brave Search (chave do servico Brave, nao do provedor de chat). */
class BraveSearchBackend(
    private val apiKey: String,
    private val transport: HttpTransport = JavaHttpTransport(),
    private val language: String = "pt",
) : SearchBackend {
    override fun search(query: String): List<SearchHit> {
        val key = apiKey.trim()
        val clean = query.trim()
        if (key.isEmpty()) throw AiException("Falta a chave do Brave Search.")
        if (clean.isEmpty()) throw AiException("Consulta vazia.")
        if (clean.length > 600) throw AiException("A consulta passa o limite de 600 caracteres.")
        val url = "https://api.search.brave.com/res/v1/web/search?q=" + URLEncoder.encode(clean, "UTF-8") +
            "&country=ALL&search_lang=$language&count=8"
        val result = transport.send(
            "GET", url, mapOf("Accept" to "application/json", "X-Subscription-Token" to key), null, null, { false },
        )
        if (result.status !in 200..299) throw AiException("Brave Search falhou: HTTP ${result.status}", result.status)
        val root = try {
            JSONObject(result.body)
        } catch (_: Exception) {
            throw AiException("O Brave Search devolveu JSON invalido.")
        }
        val items = root.optJSONObject("web")?.optJSONArray("results") ?: return emptyList()
        return (0 until minOf(items.length(), 8)).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val link = item.optString("url").trim()
            if (!(link.startsWith("https://") || link.startsWith("http://"))) return@mapNotNull null
            SearchHit(item.optString("title").trim().ifBlank { link }, link, item.optString("description").trim())
        }
    }
}

/** Tenta os motores em ordem; devolve os primeiros resultados nao vazios. Se todos falharem, lanca o ultimo erro. */
class CompositeSearchBackend(private val backends: List<SearchBackend>) : SearchBackend {
    override fun search(query: String): List<SearchHit> {
        var lastError: AiException? = null
        for (backend in backends) {
            try {
                val hits = backend.search(query)
                if (hits.isNotEmpty()) return hits
            } catch (error: AiException) {
                lastError = error
            }
        }
        throw lastError ?: AiException("Nenhum motor de busca devolveu resultados.")
    }
}
