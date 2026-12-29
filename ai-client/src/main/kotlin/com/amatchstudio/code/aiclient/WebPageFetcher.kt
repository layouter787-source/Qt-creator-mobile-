package com.amatchstudio.code.aiclient

import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.Charset

/** Protecao contra SSRF: o agente so pode ler paginas publicas, nunca a rede local do aparelho/usuario. */
object UrlSafety {
    private val defaultResolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }

    fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) {
            return false
        }
        val bytes = address.address
        if (address is Inet4Address) {
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            val third = bytes[2].toInt() and 0xFF
            if (first == 0) return false
            if (first == 100 && second in 64..127) return false // CGNAT
            if (first == 192 && second == 0 && third == 0) return false
            if (first == 198 && (second == 18 || second == 19)) return false
            if (first >= 240) return false
        } else if (address is Inet6Address) {
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return false // fc00::/7 (unique local)
        }
        return true
    }

    /** Devolve a URI se for http/https, sem credenciais, porta 80/443 e SO resolver para enderecos publicos. */
    fun check(url: String, resolver: (String) -> List<InetAddress> = defaultResolver): URI? {
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        if (uri.userInfo != null) return null
        if (uri.port != -1 && uri.port != 80 && uri.port != 443) return null
        val addresses = try {
            resolver(host)
        } catch (_: Exception) {
            return null
        }
        if (addresses.isEmpty() || !addresses.all(::isPublicAddress)) return null
        return uri
    }
}

/** HTML -> texto legivel (puro, testado). */
object HtmlText {
    private val entities = mapOf(
        "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&nbsp;" to " ",
    )

    fun decodeEntities(text: String): String {
        var result = text
        entities.forEach { (entity, value) -> result = result.replace(entity, value) }
        result = Regex("&#(\\d{1,7});").replace(result) { match ->
            val code = match.groupValues[1].toInt()
            if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
        }
        result = Regex("&#[xX]([0-9a-fA-F]{1,6});").replace(result) { match ->
            val code = match.groupValues[1].toInt(16)
            if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
        }
        return result
    }

    fun title(html: String): String? =
        Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)
            ?.let { decodeEntities(it).replace(Regex("\\s+"), " ").trim() }
            ?.takeIf { it.isNotEmpty() }

    fun toText(html: String): String {
        var text = html
        text = text.replace(Regex("(?is)<!--.*?-->"), " ")
        text = text.replace(Regex("(?is)<(script|style|noscript|svg|template|iframe)\\b.*?</\\1\\s*>"), " ")
        text = text.replace(Regex("(?i)<(br|/p|/div|/li|/tr|/h[1-6]|/section|/article|/blockquote|/pre|/table|/ul|/ol)\\b[^>]*>"), "\n")
        text = text.replace(Regex("(?s)<[^>]+>"), " ")
        text = decodeEntities(text)
        text = text.lines().joinToString("\n") { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
        return text.replace(Regex("\\n{3,}"), "\n\n").trim()
    }
}

/**
 * Leitor de paginas seguro: segue redirecionamentos manualmente (revalidando CADA destino contra
 * [UrlSafety]), limita tamanho/tempo e so aceita texto/HTML/JSON/XML.
 */
class SafePageFetcher(
    private val resolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val connect: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
    private val maxBytes: Int = 1_500_000,
    private val maxRedirects: Int = 5,
    private val maxChars: Int = 200_000,
) : PageFetcher {

    override fun fetch(url: String): String? = request(url, "text/html,application/xhtml+xml,text/plain,application/json;q=0.8,*/*;q=0.1") { connection, contentType ->
        val isHtml = "html" in contentType
        val isText = isHtml || contentType.startsWith("text/") || "json" in contentType || "xml" in contentType
        if (!isText) return@request null
        val bytes = readLimited(connection) ?: return@request null
        val charset = Regex("charset=([\\w-]+)").find(contentType)?.groupValues?.get(1)
            ?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        val body = String(bytes, charset)
        val text = if (isHtml) HtmlText.toText(body) else body.trim()
        text.take(maxChars).takeIf { it.isNotBlank() }
    }

    /** Uma imagem da internet, com as mesmas regras das páginas. null se passar do limite, porque cortada não se vê. */
    fun image(url: String): ByteArray? = request(url, "image/webp,image/png,image/jpeg,image/*;q=0.8") { connection, contentType ->
        if (!contentType.startsWith("image/")) null else readLimited(connection)?.takeIf { it.size < maxBytes }
    }

    private fun <T : Any> request(url: String, accept: String, read: (HttpURLConnection, String) -> T?): T? {
        var current = UrlSafety.check(url, resolver) ?: return null
        for (hop in 0..maxRedirects) {
            val connection = try {
                connect(current)
            } catch (_: Exception) {
                return null
            }
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AMATCH-Studio-Code-DeepSearch")
                connection.setRequestProperty("Accept", accept)
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: return null
                    current = UrlSafety.check(current.resolve(location).toString(), resolver) ?: return null
                    continue
                }
                if (code !in 200..299) return null
                return read(connection, connection.contentType?.lowercase().orEmpty())
            } catch (_: java.io.IOException) {
                return null
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun readLimited(connection: HttpURLConnection): ByteArray? {
        val declared = connection.contentLengthLong
        if (declared > maxBytes * 4L) return null
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8 * 1024)
            while (out.size() < maxBytes) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, minOf(read, maxBytes - out.size()))
            }
        }
        return out.toByteArray()
    }
}
