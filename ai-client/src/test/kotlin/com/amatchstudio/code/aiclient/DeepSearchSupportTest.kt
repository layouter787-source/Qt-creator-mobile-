package com.amatchstudio.code.aiclient

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeepSearchSupportTest {

    // ------------------------------------------------------------------ texto

    @Test
    fun `trecho escolhido prefere paragrafos relevantes e mantem a ordem`() {
        val text = listOf(
            "Paragrafo sem relacao nenhuma com o assunto da pergunta feita pelo usuario aqui.",
            "O compilador kotlin embutido no aplicativo evita downloads no aparelho do usuario.",
            "Outro paragrafo irrelevante sobre culinaria e receitas de bolo de cenoura caseiro.",
            "Embutir o kotlin e o compilador reduz falhas de rede durante a instalacao inicial.",
        ).joinToString("\n")
        val excerpt = DeepSearchText.selectExcerpt(text, DeepSearchText.terms("compilador kotlin embutido"), 200)
        assertTrue(excerpt.contains("compilador kotlin embutido"), excerpt)
        assertTrue(!excerpt.contains("culinaria"), excerpt)
        assertTrue(excerpt.length <= 200 + 1)
    }

    @Test
    fun `urls equivalentes tem a mesma forma canonica`() {
        val a = DeepSearchText.canonicalUrl("https://www.Example.com/a/?utm_source=x&b=2&a=1#frag")
        val b = DeepSearchText.canonicalUrl("http://example.com/a?a=1&b=2")
        assertEquals(a, b)
    }

    @Test
    fun `json e extraido mesmo com cercas e texto ao redor`() {
        val json = DeepSearchText.extractJson("claro!\n```json\n{\"queries\":[\"x\"]}\n```")
        assertEquals("x", json!!.getJSONArray("queries").getString(0))
        assertNull(DeepSearchText.extractJson("sem json"))
    }

    @Test
    fun `html vira texto sem scripts estilos nem tags e decodifica entidades`() {
        val html = """
            <html><head><title> Ola &amp; mundo </title><style>p{color:red}</style></head>
            <body><script>alert(1)</script><h1>Titulo</h1><p>Um &lt;exemplo&gt; &#233; &#x41;</p><p>Segundo<br>paragrafo</p>
            <!-- comentario --></body></html>
        """.trimIndent()
        val text = HtmlText.toText(html)
        assertTrue(!text.contains("alert") && !text.contains("color:red") && !text.contains("comentario"), text)
        assertTrue(text.contains("Um <exemplo> \u00e9 A"), text)
        assertTrue(text.contains("Segundo\nparagrafo"), text)
        assertEquals("Ola & mundo", HtmlText.title(html))
    }

    // ------------------------------------------------------------------ SSRF

    @Test
    fun `enderecos privados e especiais sao recusados`() {
        listOf(
            "127.0.0.1", "10.0.0.5", "192.168.1.9", "172.16.0.1", "169.254.169.254", "100.64.0.1",
            "0.0.0.0", "224.0.0.1", "::1", "fc00::1", "fe80::1",
        ).forEach { literal ->
            assertTrue(!UrlSafety.isPublicAddress(InetAddress.getByName(literal)), literal)
        }
        listOf("93.184.216.34", "8.8.8.8", "2606:4700:4700::1111").forEach { literal ->
            assertTrue(UrlSafety.isPublicAddress(InetAddress.getByName(literal)), literal)
        }
    }

    @Test
    fun `urls perigosas sao recusadas antes de qualquer conexao`() {
        val publicResolver: (String) -> List<InetAddress> = { listOf(InetAddress.getByName("93.184.216.34")) }
        val privateResolver: (String) -> List<InetAddress> = { listOf(InetAddress.getByName("127.0.0.1")) }

        assertNotNull(UrlSafety.check("https://example.com/a", publicResolver))
        assertNull(UrlSafety.check("https://localhost.example/a", privateResolver))
        assertNull(UrlSafety.check("http://user:senha@example.com/", publicResolver))
        assertNull(UrlSafety.check("https://example.com:8443/", publicResolver))
        assertNull(UrlSafety.check("ftp://example.com/", publicResolver))
        assertNull(UrlSafety.check("file:///etc/passwd", publicResolver))
        assertNull(UrlSafety.check("http://169.254.169.254/latest/meta-data")) // metadados de nuvem, IP literal
        assertNull(UrlSafety.check("nao e url", publicResolver))
    }

    private class FakeConnection(
        url: URL,
        private val code: Int,
        private val headers: Map<String, String> = emptyMap(),
        private val body: ByteArray = ByteArray(0),
        private val type: String? = null,
    ) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getHeaderField(name: String?): String? = headers[name]
        override fun getContentType(): String? = type
        override fun getContentLengthLong(): Long = body.size.toLong()
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
    }

    private val resolver: (String) -> List<InetAddress> = { host ->
        listOf(InetAddress.getByName(if (host == "evil.test") "127.0.0.1" else "93.184.216.34"))
    }

    @Test
    fun `redirecionamento para rede interna e recusado e nao conecta`() {
        val connected = mutableListOf<String>()
        val fetcher = SafePageFetcher(
            resolver = resolver,
            connect = { uri ->
                connected += uri.host
                FakeConnection(uri.toURL(), 302, headers = mapOf("Location" to "http://evil.test/segredo"))
            },
        )
        assertNull(fetcher.fetch("https://ok.test/inicio"))
        assertEquals(listOf("ok.test"), connected)
    }

    @Test
    fun `pagina html publica e lida e convertida em texto`() {
        val html = "<html><body><p>Conteudo da pagina de teste</p><script>x()</script></body></html>"
        val fetcher = SafePageFetcher(
            resolver = resolver,
            connect = { uri -> FakeConnection(uri.toURL(), 200, body = html.toByteArray(), type = "text/html; charset=utf-8") },
        )
        assertEquals("Conteudo da pagina de teste", fetcher.fetch("https://ok.test/p"))
    }

    @Test
    fun `redirecionamento para pagina publica e seguido`() {
        var hop = 0
        val fetcher = SafePageFetcher(
            resolver = resolver,
            connect = { uri ->
                if (hop++ == 0) {
                    FakeConnection(uri.toURL(), 301, headers = mapOf("Location" to "/final"))
                } else {
                    FakeConnection(uri.toURL(), 200, body = "texto final".toByteArray(), type = "text/plain")
                }
            },
        )
        assertEquals("texto final", fetcher.fetch("https://ok.test/inicio"))
    }

    @Test
    fun `conteudo binario e erros http devolvem null`() {
        val binary = SafePageFetcher(
            resolver = resolver,
            connect = { uri -> FakeConnection(uri.toURL(), 200, body = ByteArray(10), type = "application/octet-stream") },
        )
        assertNull(binary.fetch("https://ok.test/arquivo.zip"))
        val missing = SafePageFetcher(resolver = resolver, connect = { uri -> FakeConnection(uri.toURL(), 404) })
        assertNull(missing.fetch("https://ok.test/nada"))
    }

    // ------------------------------------------------------------------ motores de busca

    @Test
    fun `resultados do duckduckgo sao lidos e anuncios descartados`() {
        val html = """
            <div class="result"><h2><a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpage%3Fa%3D1&amp;rut=abc">Example <b>Page</b></a></h2>
            <a class="result__snippet" href="x">Um <b>resumo</b> &amp; mais</a></div>
            <div class="result result--ad"><a class="result__a" href="https://duckduckgo.com/y.js?ad=1">Anuncio</a><a class="result__snippet" href="x">ad</a></div>
            <div class="result"><a class="result__a" href="https://kotlinlang.org/docs/">Kotlin Docs</a><a class="result__snippet" href="x">Docs oficiais</a></div>
        """.trimIndent()
        val hits = DuckDuckGoHtml.parse(html)
        assertEquals(2, hits.size)
        assertEquals(SearchHit("Example Page", "https://example.com/page?a=1", "Um resumo & mais"), hits[0])
        assertEquals("https://kotlinlang.org/docs/", hits[1].url)
        assertEquals("Docs oficiais", hits[1].snippet)
    }

    private fun transportReturning(status: Int, body: String) = object : HttpTransport {
        override fun send(
            method: String, url: String, headers: Map<String, String>, body: String?,
            onLine: ((String) -> Unit)?, shouldStop: () -> Boolean,
        ) = HttpResult(status, bodyText)
        private val bodyText = body
    }

    @Test
    fun `duckduckgo limitado por captcha vira erro claro`() {
        val error = assertFailsWith<AiException> { DuckDuckGoHtmlSearch(transportReturning(202, "")).search("x") }
        assertTrue(error.message!!.contains("limitou"), error.message)
    }

    @Test
    fun `brave devolve resultados estruturados`() {
        val json = """{"web":{"results":[{"title":"T","url":"https://a.com/x","description":"D"},{"title":"ruim","url":"ftp://b.com"}]}}"""
        val hits = BraveSearchBackend("chave", transportReturning(200, json)).search("kotlin")
        assertEquals(listOf(SearchHit("T", "https://a.com/x", "D")), hits)
        assertFailsWith<AiException> { BraveSearchBackend(" ", transportReturning(200, json)).search("x") }
    }

    @Test
    fun `composto usa o proximo motor quando um falha ou vem vazio`() {
        val failing = SearchBackend { throw AiException("sem chave") }
        val empty = SearchBackend { emptyList() }
        val good = SearchBackend { listOf(SearchHit("ok", "https://ok.com", "")) }
        assertEquals(1, CompositeSearchBackend(listOf(failing, empty, good)).search("x").size)
        val error = assertFailsWith<AiException> { CompositeSearchBackend(listOf(failing)).search("x") }
        assertEquals("sem chave", error.message)
    }
}
