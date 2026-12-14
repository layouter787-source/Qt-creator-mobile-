package com.qtcreatormobile.app.ai

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pesquisa imagens no Wikimedia Commons e devolve URLs HTTPS, página de origem e licença.
 * Nunca executa conteúdo descarregado; os thumbnails são apresentados pelo loader de imagens.
 */
class PublicImageSearch(
    private val connectTimeoutMs: Int = 12_000,
    private val readTimeoutMs: Int = 20_000,
    private val maxResponseBytes: Int = 2 * 1024 * 1024,
) {
    fun search(query: String): String {
        val clean = query.trim().take(180)
        require(clean.length >= 2) { "Escreve pelo menos dois caracteres para pesquisar imagens." }
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
        val endpoint = "https://commons.wikimedia.org/w/api.php" +
            "?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=8" +
            "&gsrsearch=$encoded&prop=imageinfo&iiprop=url%7Cextmetadata&iiurlwidth=960"
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "AMATCHStudioCode/1.0 (Android; image search)")
        connection.setRequestProperty("Accept", "application/json")
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Wikimedia Commons respondeu HTTP $status.")
            }
            val type = connection.contentType.orEmpty().lowercase()
            if (!type.contains("json")) throw IllegalStateException("O serviço de imagens não devolveu JSON.")
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxResponseBytes) throw IllegalStateException("A resposta da pesquisa excedeu o limite permitido.")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val root = JSONObject(bytes.toString(StandardCharsets.UTF_8))
            val pages = root.optJSONObject("query")?.optJSONObject("pages")
                ?: return "Não encontrei imagens para: $clean."
            val items = JSONArray()
            val iterator = pages.keys()
            while (iterator.hasNext() && items.length() < 8) {
                val page = pages.optJSONObject(iterator.next()) ?: continue
                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val thumbnail = trustedWikimediaUrl(info.optString("thumburl"))
                    ?: trustedWikimediaUrl(info.optString("url"))
                    ?: continue
                val source = trustedWikimediaUrl(info.optString("descriptionurl")) ?: continue
                val metadata = info.optJSONObject("extmetadata")
                val license = metadata?.optJSONObject("LicenseShortName")?.optString("value").orEmpty()
                    .replace(Regex("<[^>]*>"), "")
                    .take(100)
                val title = page.optString("title").removePrefix("File:").take(140)
                val attribution = metadata?.optJSONObject("Artist")?.optString("value").orEmpty()
                    .replace(Regex("<[^>]*>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .take(180)
                val description = metadata?.optJSONObject("ImageDescription")?.optString("value").orEmpty()
                    .replace(Regex("<[^>]*>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .take(260)
                items.put(
                    JSONObject()
                        .put("url", thumbnail)
                        .put("title", title)
                        .put("description", description)
                        .put("source_url", source)
                        .put("license", license.ifBlank { "Consultar a página de origem" })
                        .put("attribution", attribution),
                )
            }
            if (items.length() == 0) return "Não encontrei imagens públicas utilizáveis para: $clean."
            return buildString {
                appendLine("Resultados de pesquisa em Wikimedia Commons para: $clean")
                appendLine("Usa apenas os URLs e metadados abaixo. Mantém a atribuição e a licença visíveis:")
                append(JSONObject().put("type", "gallery").put("title", "Imagens: $clean").put("items", items).toString())
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun trustedWikimediaUrl(raw: String): String? = runCatching {
        val url = URL(raw)
        val host = url.host.lowercase()
        if (url.protocol != "https" || host != "commons.wikimedia.org" && host != "upload.wikimedia.org") null
        else url.toString().takeIf { it.length <= 2_048 }
    }.getOrNull()
}
