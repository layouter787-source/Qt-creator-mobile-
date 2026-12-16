package com.amatchstudio.code.aiclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BraveWebSearchTest {
    private class FakeTransport(private val body: String) : HttpTransport {
        var method: String? = null
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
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
            return HttpResult(200, this@FakeTransport.body)
        }
    }

    @Test
    fun `sends Brave credentials separately from the chat provider and parses citations`() {
        val transport = FakeTransport(
            """{"web":{"results":[{"title":"Fonte de teste","url":"https://example.org/article","description":"Resumo verificável","page_age":"2 days ago"}]}}""",
        )
        val result = BraveWebSearch(transport).search("brave-secret", "notícias recentes em Angola")

        assertEquals("GET", transport.method)
        assertTrue(transport.url!!.startsWith("https://api.search.brave.com/res/v1/web/search?"))
        assertTrue(transport.url!!.contains("not%C3%ADcias"))
        assertEquals("brave-secret", transport.headers["X-Subscription-Token"])
        assertEquals("Fonte de teste", result.citations.single().title)
        assertTrue(result.text.contains("Resumo verificável"))
        assertTrue(result.text.contains("Data da página"))
    }
}
