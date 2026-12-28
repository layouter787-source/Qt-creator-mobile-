package com.amatchstudio.code.aiclient

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentTurnTest {
    private class Transport(private val answers: List<Pair<Int, List<String>>>) : HttpTransport {
        val bodies = mutableListOf<JSONObject>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?, onLine: ((String) -> Unit)?, shouldStop: () -> Boolean): HttpResult {
            val (status, lines) = answers[minOf(bodies.size, answers.lastIndex)]
            bodies += JSONObject(body!!)
            if (status != 200) return HttpResult(status, lines.joinToString("\n"))
            lines.forEach { onLine?.invoke(it) }
            return HttpResult(200, "")
        }
    }

    private val read = ToolSpec("read_file", "Lê", """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""")
    private val openai = ProviderConfig("1", "X", "https://api.example.com/v1", ApiFormat.OPENAI_COMPATIBLE, "m", "k")
    private val anthropic = ProviderConfig("2", "A", "https://api.anthropic.com/v1", ApiFormat.ANTHROPIC, "c", "k")
    private val ask = listOf(ChatMessage(ChatMessage.USER, "lê"))

    @Test
    fun `openai tool calls arrive in fragments and stay separate`() {
        val transport = Transport(listOf(200 to listOf(
            """data: {"choices":[{"delta":{"content":"Vou ler."}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"read_file","arguments":"{\"pa"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"th\":\"A.kt\"}"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"b","function":{"name":"read_file","arguments":"{\"path\":\"B.kt\"}"}}]}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            "data: [DONE]",
        )))
        val text = StringBuilder()
        val reply = AiClient(openai, transport).agentTurn(ask, listOf(read)) { text.append(it) }
        assertEquals("Vou ler.", text.toString())
        assertEquals(listOf(ToolCall("a", "read_file", """{"path":"A.kt"}"""), ToolCall("b", "read_file", """{"path":"B.kt"}""")), reply.calls)
        assertFalse(reply.truncated)
        assertEquals("read_file", transport.bodies.single().getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name"))
    }

    @Test
    fun `anthropic tool use blocks become tool calls`() {
        val transport = Transport(listOf(200 to listOf(
            """data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t1","name":"read_file","input":{}}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"path\":"}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"A.kt\"}"}}""",
            """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
            """data: {"type":"message_stop"}""",
        )))
        val reply = AiClient(anthropic, transport).agentTurn(ask, listOf(read)) {}
        assertEquals(listOf(ToolCall("t1", "read_file", """{"path":"A.kt"}""")), reply.calls)
        assertTrue(transport.bodies.single().getJSONArray("tools").getJSONObject(0).has("input_schema"))
    }

    @Test
    fun `results go back in the shape each service expects`() {
        val conversation = ask + ChatMessage(ChatMessage.ASSISTANT, "", listOf(ToolCall("a", "read_file", """{"path":"A"}"""), ToolCall("b", "read_file", """{"path":"B"}"""))) +
            ChatMessage(ChatMessage.TOOL, "um", toolCallId = "a") + ChatMessage(ChatMessage.TOOL, "dois", toolCallId = "b")
        val o = Transport(listOf(200 to listOf("""data: {"choices":[{"delta":{"content":"ok"}}]}""", "data: [DONE]")))
        AiClient(openai, o).agentTurn(conversation, listOf(read)) {}
        val sent = o.bodies.single().getJSONArray("messages")
        assertEquals(4, sent.length())
        assertEquals("b", sent.getJSONObject(3).getString("tool_call_id"))
        assertEquals("a", sent.getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0).getString("id"))

        val a = Transport(listOf(200 to listOf("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"ok"}}""", """data: {"type":"message_stop"}""")))
        AiClient(anthropic, a).agentTurn(conversation, listOf(read)) {}
        val messages = a.bodies.single().getJSONArray("messages")
        // Os dois resultados têm de ir na mesma mensagem do utilizador.
        assertEquals(3, messages.length())
        val results = messages.getJSONObject(2).getJSONArray("content")
        assertEquals(listOf("a", "b"), (0 until results.length()).map { results.getJSONObject(it).getString("tool_use_id") })
    }

    @Test
    fun `a cut reply is reported and a token limit is retried lower`() {
        val transport = Transport(listOf(
            400 to listOf("""{"error":{"message":"max_tokens is too large"}}"""),
            200 to listOf("""data: {"choices":[{"delta":{"content":"meio"},"finish_reason":"length"}]}""", "data: [DONE]"),
        ))
        val reply = AiClient(openai, transport).agentTurn(ask, listOf(read)) {}
        assertTrue(reply.truncated)
        assertEquals(2, transport.bodies.size)
        assertTrue(transport.bodies[1].toString().contains("4096"))
    }
}
