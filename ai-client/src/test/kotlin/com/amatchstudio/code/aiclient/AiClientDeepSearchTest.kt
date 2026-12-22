package com.amatchstudio.code.aiclient

import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiClientDeepSearchTest {

    private fun user(text: String) = listOf(ChatMessage(ChatMessage.USER, text))

    @Test
    fun `so o comando no inicio da ultima mensagem do utilizador ativa a pesquisa`() {
        assertEquals("kotlin 2.5", DeepSearchCommand.queryOf(user("/deep kotlin 2.5")))
        assertEquals("x", DeepSearchCommand.queryOf(user("  /Pesquisa x\n\ncontexto anexado")))
        assertEquals("", DeepSearchCommand.queryOf(user("/deepsearch")))
        assertNull(DeepSearchCommand.queryOf(user("explica /deep por favor")))
        assertNull(DeepSearchCommand.queryOf(user("/deeper analise")))
        assertNull(
            DeepSearchCommand.queryOf(
                listOf(ChatMessage(ChatMessage.USER, "/deep a"), ChatMessage(ChatMessage.ASSISTANT, "ok")),
            ),
        )
    }

    private val config = ProviderConfig("t", "Teste", "https://api.exemplo.test/v1", ApiFormat.OPENAI_COMPATIBLE, "modelo", "chave")

    private fun sse(content: String): String {
        val delta = JSONObject().put("delta", JSONObject().put("content", content))
        return "data: " + JSONObject().put("choices", JSONArray().put(delta))
    }

    @Test
    fun `o comando pesquisa com o modelo escolhido e devolve passos e fontes`() {
        val transport = object : HttpTransport {
            override fun send(
                method: String, url: String, headers: Map<String, String>, body: String?,
                onLine: ((String) -> Unit)?, shouldStop: () -> Boolean,
            ): HttpResult {
                val request = body.orEmpty()
                val reply = when {
                    "planeja" in request -> "{\"queries\":[\"q\"]}"
                    "avalia" in request -> "{\"enough\":true}"
                    else -> "Resposta com fonte [1]"
                }
                onLine?.invoke(sse(reply))
                return HttpResult(200, "")
            }
        }
        val client = AiClient(
            config,
            transport,
            searchBackend = { listOf(SearchHit("Titulo", "https://exemplo.com/a", "resumo")) },
            pageFetcher = { "Conteudo longo da pagina sobre o assunto pesquisado pelo utilizador agora." },
        )
        val streamed = StringBuilder()

        val answer = client.chat(user("/deep assunto"), onDelta = { streamed.append(it) })

        assertEquals(streamed.toString(), answer)
        assertTrue(answer.contains("- Pesquisando: q"), answer)
        assertTrue(answer.contains("Resposta com fonte [1]"), answer)
        assertTrue(answer.contains("[Titulo](https://exemplo.com/a)"), answer)
    }
}
