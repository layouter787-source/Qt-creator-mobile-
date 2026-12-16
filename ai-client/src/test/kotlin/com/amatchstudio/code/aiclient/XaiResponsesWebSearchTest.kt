package com.amatchstudio.code.aiclient

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class XaiResponsesWebSearchTest {
    private class FakeTransport(private val body: String) : HttpTransport {
        var method: String? = null
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var requestBody: String? = null

        override fun send(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
            onLine: ((String) -> Unit)?,
            shouldStop: () -> Boolean,
        ): HttpResult {
            this.method = method
            this.url = url
            this.headers = headers
            this.requestBody = body
            return HttpResult(200, this@FakeTransport.body)
        }
    }

    private fun config(
        baseUrl: String = "https://api.x.ai/v1",
        apiKey: String = "xai-secret",
    ) = ProviderConfig(
        id = "xai",
        name = "xAI",
        baseUrl = baseUrl,
        format = ApiFormat.OPENAI_COMPATIBLE,
        model = "grok-4.7",
        apiKey = apiKey,
    )

    @Test
    fun `uses official xAI Responses web search and keeps returned citations`() {
        val transport = FakeTransport(
            """{"output":[{"type":"message","content":[{"type":"output_text","text":"Resposta com fontes.","annotations":[{"type":"url_citation","title":"Documentação","url":"https://example.org/docs"}]}]}]}""",
        )

        val result = XaiResponsesWebSearch(transport).search(config(), "Kotlin 2.5")

        assertEquals("POST", transport.method)
        assertEquals("https://api.x.ai/v1/responses", transport.url)
        assertEquals("Bearer xai-secret", transport.headers["Authorization"])
        val body = JSONObject(transport.requestBody!!)
        assertEquals("grok-4.7", body.getString("model"))
        assertEquals("web_search", body.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertEquals("Resposta com fontes.", result.text)
        assertEquals("https://example.org/docs", result.citations.single().url)
    }

    @Test
    fun `refuses custom endpoint before sending the xAI API key`() {
        val transport = FakeTransport("""{"output":[]}""")
        kotlin.test.assertFailsWith<AiException> {
            XaiResponsesWebSearch(transport).search(config(baseUrl = "https://proxy.example.org/v1"), "query")
        }
        assertEquals(null, transport.method)
        assertTrue(transport.headers.isEmpty())
    }
}
