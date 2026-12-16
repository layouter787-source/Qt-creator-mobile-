package com.amatchstudio.code.aiclient

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnthropicWebSearchTest {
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

    @Test
    fun `invokes native Anthropic web search and preserves source citations`() {
        val transport = FakeTransport(
            """{"content":[{"type":"web_search_tool_result","content":[{"type":"web_search_result","title":"Fonte oficial","url":"https://example.org/official","page_age":"today"}]},{"type":"text","text":"A resposta encontrada."}]}""",
        )
        val config = ProviderConfig(
            id = "anthropic",
            name = "Anthropic",
            baseUrl = "https://api.anthropic.com/v1",
            format = ApiFormat.ANTHROPIC,
            model = "claude-sonnet",
            apiKey = "anthropic-secret",
        )

        val result = AnthropicWebSearch(transport).search(config, "pesquisa técnica")

        assertEquals("POST", transport.method)
        assertEquals("https://api.anthropic.com/v1/messages", transport.url)
        assertEquals("anthropic-secret", transport.headers["x-api-key"])
        assertEquals("2023-06-01", transport.headers["anthropic-version"])
        val body = JSONObject(transport.requestBody!!)
        assertEquals("claude-sonnet", body.getString("model"))
        assertEquals("web_search_20250305", body.getJSONArray("tools").getJSONObject(0).getString("type"))
        assertEquals("A resposta encontrada.", result.text)
        assertEquals("https://example.org/official", result.citations.single().url)
    }

    @Test
    fun `rejects a custom endpoint before sending the Anthropic API key`() {
        val transport = FakeTransport("""{"content":[]}""")
        val config = ProviderConfig(
            id = "anthropic-proxy",
            name = "Anthropic proxy",
            baseUrl = "https://proxy.example.org/v1",
            format = ApiFormat.ANTHROPIC,
            model = "claude-sonnet",
            apiKey = "secret-that-must-not-leak",
        )
        kotlin.test.assertFailsWith<AiException> {
            AnthropicWebSearch(transport).search(config, "query")
        }
        assertEquals(null, transport.method)
    }

    @Test
    fun `rejects a non Anthropic provider without sending a request`() {
        val transport = FakeTransport("""{"content":[]}""")
        val config = ProviderConfig(
            id = "openrouter",
            name = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            format = ApiFormat.OPENAI_COMPATIBLE,
            model = "test/model",
            apiKey = "secret",
        )
        kotlin.test.assertFailsWith<AiException> {
            AnthropicWebSearch(transport).search(config, "query")
        }
        assertEquals(null, transport.method)
    }
}
