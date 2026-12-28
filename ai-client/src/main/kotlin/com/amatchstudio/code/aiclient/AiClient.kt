package com.amatchstudio.code.aiclient

import org.json.JSONArray
import org.json.JSONObject

/** Monta a URL base removendo sufixos que o usuario costuma colar junto (ex.: /chat/completions). */
internal fun normalizeBase(baseUrl: String): String {
    var base = baseUrl.trim().trimEnd('/')
    var changed = true
    while (changed) {
        changed = false
        for (suffix in listOf("/chat/completions", "/messages", "/models")) {
            if (base.endsWith(suffix)) {
                base = base.removeSuffix(suffix).trimEnd('/')
                changed = true
            }
        }
    }
    return base
}

/** Interpreta as linhas de uma resposta em streaming (SSE) e devolve so o texto novo. */
internal class DeltaParser(private val format: ApiFormat) {
    var error: String? = null
        private set
    private val raw = StringBuilder()

    /** O modelo já mandou raciocínio: está a trabalhar, mesmo sem texto da resposta. */
    var thinking = false
        private set

    /** A resposta acabou por falta de espaço, não porque o modelo tivesse terminado. */
    var truncated = false
        private set

    private class PartialCall(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())
    private val calls = sortedMapOf<Int, PartialCall>()

    fun toolCalls(): List<ToolCall> = calls.values.filter { it.name.isNotBlank() }.mapIndexed { index, call ->
        ToolCall(call.id.ifBlank { "call_$index" }, call.name, call.arguments.toString().ifBlank { "{}" })
    }

    /** Os pedidos chegam aos bocados: primeiro o nome, depois os argumentos letra a letra. */
    private fun collectCalls(json: JSONObject) {
        when (format) {
            ApiFormat.OPENAI_COMPATIBLE -> {
                val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: return
                if (choice.opt("finish_reason") == "length") truncated = true
                val items = (choice.optJSONObject("delta") ?: choice.optJSONObject("message"))?.optJSONArray("tool_calls") ?: return
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val call = calls.getOrPut(item.optInt("index", i)) { PartialCall() }
                    item.text("id")?.let { call.id = it }
                    val function = item.optJSONObject("function") ?: continue
                    function.text("name")?.let { call.name = it }
                    when (val arguments = function.opt("arguments")) {
                        is String -> call.arguments.append(arguments)
                        is JSONObject -> call.arguments.append(arguments.toString())
                    }
                }
            }
            ApiFormat.ANTHROPIC -> when (json.optString("type")) {
                "content_block_start" -> json.optJSONObject("content_block")?.takeIf { it.optString("type") == "tool_use" }?.let {
                    calls[json.optInt("index")] = PartialCall(it.optString("id"), it.optString("name"))
                }
                "content_block_delta" -> json.optJSONObject("delta")?.text("partial_json")?.let { calls[json.optInt("index")]?.arguments?.append(it) }
                "message_delta" -> if (json.optJSONObject("delta")?.optString("stop_reason") == "max_tokens") truncated = true
            }
        }
    }

    fun accept(line: String): String? {
        val t = line.trim()
        if (t.isEmpty() || t.startsWith(":") || t.startsWith("event:")) return null
        if (!t.startsWith("data:")) {
            raw.append(line).append('\n')
            return null
        }
        val data = t.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return null
        val json = try {
            JSONObject(data)
        } catch (_: Exception) {
            return null
        }
        val err = json.opt("error")
        if (err is JSONObject) {
            error = err.optString("message", "Erro do provedor")
            return null
        }
        if (err is String) {
            error = err
            return null
        }
        if (json.optString("type") == "error") {
            error = "Erro do provedor"
            return null
        }
        collectCalls(json)
        val delta = when (format) {
            ApiFormat.OPENAI_COMPATIBLE -> json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
            ApiFormat.ANTHROPIC -> if (json.optString("type") == "content_block_delta") json.optJSONObject("delta") else null
        } ?: return null
        if (listOf("reasoning_content", "reasoning", "thinking").any { delta.text(it) != null }) thinking = true
        val text = delta.text(if (format == ApiFormat.ANTHROPIC) "text" else "content")
        return text?.takeIf { it.isNotEmpty() }
    }

    // optString devolveria a palavra "null" quando o servidor manda `"content": null`.
    private fun JSONObject.text(name: String): String? = (opt(name) as? String)?.takeIf { it.isNotEmpty() }

    /** Para gateways que ignoram `stream` e devolvem um JSON comum. */
    fun fallback(): String? {
        val body = raw.toString().trim()
        if (body.isEmpty()) return null
        return try {
            val json = JSONObject(body)
            if (format == ApiFormat.OPENAI_COMPATIBLE) collectCalls(json)
            when (format) {
                ApiFormat.OPENAI_COMPATIBLE ->
                    json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "")
                ApiFormat.ANTHROPIC -> {
                    val parts: JSONArray = json.optJSONArray("content") ?: return null
                    buildString {
                        for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
                    }
                }
            }?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Comando de Deep Search digitado no chat: quando a ultima mensagem e do utilizador e comeca por
 * `/deep`, `/deepsearch` ou `/pesquisa`, o [AiClient] faz a pesquisa profunda com o proprio
 * modelo escolhido (vale para todos os provedores que passam por aqui).
 */
object DeepSearchCommand {
    private val prefix = Regex("^\\s*/(deepsearch|deep|pesquisa)(\\s+|$)", RegexOption.IGNORE_CASE)

    /** A pergunta (ate a primeira linha em branco), ou null se a mensagem nao e um comando. */
    fun queryOf(messages: List<ChatMessage>): String? {
        val last = messages.lastOrNull()?.takeIf { it.role == ChatMessage.USER } ?: return null
        val match = prefix.find(last.content) ?: return null
        return last.content.substring(match.range.last + 1).substringBefore("\n\n").trim()
    }
}

/** Cliente de chat para um provedor. Uma instancia por requisicao e suficiente. */
class AiClient(
    private val config: ProviderConfig,
    private val transport: HttpTransport = JavaHttpTransport(),
    private val searchBackend: SearchBackend = DuckDuckGoHtmlSearch(transport),
    private val pageFetcher: PageFetcher = SafePageFetcher(),
) {

    private fun base(): String {
        val base = normalizeBase(config.baseUrl)
        EndpointPolicy.problemWith(base)?.let { throw AiException(it) }
        return base
    }

    private fun headers(): Map<String, String> {
        val headers = linkedMapOf("Content-Type" to "application/json", "Accept" to "application/json, text/event-stream")
        when (config.format) {
            ApiFormat.OPENAI_COMPATIBLE -> if (config.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${config.apiKey.trim()}"
            ApiFormat.ANTHROPIC -> {
                headers["x-api-key"] = config.apiKey.trim()
                headers["anthropic-version"] = "2023-06-01"
            }
        }
        return headers
    }

    internal fun chatUrl(): String = base() + if (config.format == ApiFormat.ANTHROPIC) "/messages" else "/chat/completions"

    internal fun chatBody(messages: List<ChatMessage>, maxTokens: Int, tools: List<ToolSpec> = emptyList()): String {
        val json = JSONObject()
        json.put("model", config.model.trim())
        json.put("stream", true)
        when (config.format) {
            ApiFormat.OPENAI_COMPATIBLE -> {
                json.put("messages", JSONArray(messages.map(::openAiMessage)))
                if (tools.isNotEmpty()) {
                    json.put("max_tokens", maxTokens)
                    json.put("tools", JSONArray(tools.map {
                        JSONObject().put("type", "function").put(
                            "function",
                            JSONObject().put("name", it.name).put("description", it.description).put("parameters", JSONObject(it.parameters)),
                        )
                    }))
                }
            }
            ApiFormat.ANTHROPIC -> {
                json.put("max_tokens", maxTokens)
                val system = messages.filter { it.role == ChatMessage.SYSTEM }.joinToString("\n\n") { it.content }
                if (system.isNotBlank()) json.put("system", system)
                json.put("messages", anthropicMessages(messages.filter { it.role != ChatMessage.SYSTEM }))
                if (tools.isNotEmpty()) {
                    json.put("tools", JSONArray(tools.map {
                        JSONObject().put("name", it.name).put("description", it.description).put("input_schema", JSONObject(it.parameters))
                    }))
                }
            }
        }
        return json.toString()
    }

    private fun openAiMessage(message: ChatMessage): JSONObject = JSONObject().put("role", message.role).put("content", message.content).apply {
        message.toolCallId?.let { put("tool_call_id", it) }
        if (message.toolCalls.isNotEmpty()) {
            put("tool_calls", JSONArray(message.toolCalls.map {
                JSONObject().put("id", it.id).put("type", "function").put("function", JSONObject().put("name", it.name).put("arguments", it.arguments))
            }))
        }
    }

    /** Aqui os resultados são blocos de uma mensagem do utilizador, e os de um mesmo turno têm de ir juntos. */
    private fun anthropicMessages(messages: List<ChatMessage>): JSONArray {
        val out = JSONArray()
        var results: JSONArray? = null
        for (message in messages) {
            if (message.role == ChatMessage.TOOL) {
                val blocks = results ?: JSONArray().also {
                    results = it
                    out.put(JSONObject().put("role", ChatMessage.USER).put("content", it))
                }
                blocks.put(JSONObject().put("type", "tool_result").put("tool_use_id", message.toolCallId).put("content", message.content))
                continue
            }
            results = null
            if (message.toolCalls.isEmpty()) {
                out.put(JSONObject().put("role", message.role).put("content", message.content))
                continue
            }
            val blocks = JSONArray()
            if (message.content.isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", message.content))
            message.toolCalls.forEach {
                val input = runCatching { JSONObject(it.arguments) }.getOrDefault(JSONObject())
                blocks.put(JSONObject().put("type", "tool_use").put("id", it.id).put("name", it.name).put("input", input))
            }
            out.put(JSONObject().put("role", message.role).put("content", blocks))
        }
        return out
    }

    /** Um turno do agente: o modelo pode falar, pedir ferramentas, ou as duas coisas. */
    fun agentTurn(
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        maxTokens: Int = 16_384,
        shouldStop: () -> Boolean = { false },
        onThinking: () -> Unit = {},
        onDelta: (String) -> Unit,
    ): AgentReply {
        if (config.model.isBlank()) throw AiException("Escolha um modelo nas configurações do provedor.")
        val query = DeepSearchCommand.queryOf(messages)
        if (query != null) return AgentReply(deepSearch(query, maxTokens, shouldStop, onDelta))
        return try {
            reply(messages, maxTokens, tools, shouldStop, onThinking, onDelta)
        } catch (e: AiException) {
            // Há modelos com um limite de resposta mais baixo, e recusam o pedido inteiro por isso.
            if (e.status != 400 || maxTokens <= 4_096 || e.message?.contains("tokens", ignoreCase = true) != true) throw e
            reply(messages, 4_096, tools, shouldStop, onThinking, onDelta)
        }
    }

    /** Envia a conversa e entrega o texto aos poucos em [onDelta]. Devolve a resposta completa. */
    fun chat(
        messages: List<ChatMessage>,
        maxTokens: Int = 4096,
        shouldStop: () -> Boolean = { false },
        onThinking: () -> Unit = {},
        onDelta: (String) -> Unit,
    ): String {
        if (config.model.isBlank()) throw AiException("Escolha um modelo nas configura\u00e7\u00f5es do provedor.")
        val query = DeepSearchCommand.queryOf(messages)
        return if (query != null) {
            deepSearch(query, maxTokens, shouldStop, onDelta)
        } else {
            completion(messages, maxTokens, shouldStop, onThinking, onDelta)
        }
    }

    private fun deepSearch(
        query: String,
        maxTokens: Int,
        shouldStop: () -> Boolean,
        onDelta: (String) -> Unit,
    ): String {
        val shown = StringBuilder()
        fun emit(text: String) {
            shown.append(text)
            onDelta(text)
        }
        val engine = DeepSearchEngine(
            model = { messages -> completion(messages, maxTokens, shouldStop, {}) {} },
            search = searchBackend,
            fetcher = pageFetcher,
        )
        val result = engine.run(
            question = query,
            language = "o mesmo idioma da pergunta",
            shouldStop = shouldStop,
            onProgress = { progress ->
                val line = when (progress.phase) {
                    DeepSearchPhase.PLANNING -> "Pesquisa profunda: a planear as consultas"
                    DeepSearchPhase.SEARCHING -> "Pesquisando: ${progress.detail}"
                    DeepSearchPhase.READING -> "Lendo: ${progress.detail}"
                    DeepSearchPhase.REFLECTING -> "A avaliar lacunas (${progress.detail})"
                    DeepSearchPhase.WRITING -> "A escrever a resposta (${progress.detail})"
                    DeepSearchPhase.DONE -> null
                }
                if (line != null) emit("- $line\n")
            },
        )
        emit("\n" + result.answer)
        return shown.toString()
    }

    private fun completion(
        messages: List<ChatMessage>,
        maxTokens: Int,
        shouldStop: () -> Boolean,
        onThinking: () -> Unit,
        onDelta: (String) -> Unit,
    ): String = reply(messages, maxTokens, emptyList(), shouldStop, onThinking, onDelta).text

    private fun reply(
        messages: List<ChatMessage>,
        maxTokens: Int,
        tools: List<ToolSpec>,
        shouldStop: () -> Boolean,
        onThinking: () -> Unit,
        onDelta: (String) -> Unit,
    ): AgentReply {
        val parser = DeltaParser(config.format)
        val full = StringBuilder()
        val result = transport.send(
            "POST", chatUrl(), headers(), chatBody(messages, maxTokens, tools),
            onLine = { line ->
                val before = parser.thinking
                parser.accept(line)?.let { full.append(it); onDelta(it) }
                if (parser.thinking && !before) onThinking()
            },
            shouldStop = shouldStop,
        )
        if (result.status == 499) return AgentReply(full.toString())
        if (result.status !in 200..299) throw AiException(errorMessage(result), result.status)
        parser.error?.let { throw AiException(it) }
        if (full.isEmpty()) {
            parser.fallback()?.let { full.append(it); onDelta(it) }
        }
        val calls = parser.toolCalls()
        if (full.isEmpty() && calls.isEmpty() && parser.thinking) throw AiException("O modelo pensou mas terminou sem escrever a resposta. Tenta outra vez ou escolhe outro modelo.")
        return AgentReply(full.toString(), calls, parser.truncated)
    }

    /** Lista os modelos do provedor (tambem serve de teste de chave/URL). */
    fun listModels(): List<String> {
        val result = transport.send("GET", base() + "/models", headers(), null, null) { false }
        if (result.status !in 200..299) throw AiException(errorMessage(result), result.status)
        return try {
            val data = JSONObject(result.body).optJSONArray("data") ?: JSONArray()
            (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() } }.sorted()
        } catch (e: Exception) {
            throw AiException("Resposta inesperada ao listar modelos.")
        }
    }

    /**
     * Prova que a chave e o modelo respondem: pede uma resposta e desliga ao primeiro sinal dela.
     * Listar os modelos não chega, porque há provedores que mostram a lista a qualquer pessoa.
     */
    fun checkModel(timeoutMs: Long = 40_000) {
        val start = System.nanoTime()
        var answered = false
        try {
            completion(
                listOf(ChatMessage(ChatMessage.USER, "Responde apenas: ok")), 64,
                shouldStop = { answered || (System.nanoTime() - start) / 1_000_000 > timeoutMs },
                onThinking = { answered = true },
            ) { answered = true }
        } catch (e: AiException) {
            // Quem só teve tempo de pensar também respondeu.
            if (!answered) throw e
        }
        if (!answered) throw AiException("O modelo não respondeu. Pode estar ocupado: tenta outra vez ou escolhe outro.")
    }

    internal fun errorMessage(result: HttpResult): String {
        val detail = try {
            val json = JSONObject(result.body)
            when (val err = json.opt("error")) {
                is JSONObject -> err.optString("message")
                is String -> err
                // NVIDIA e outros usam o formato "problem details": title + detail.
                else -> listOf("message", "detail", "title").firstNotNullOfOrNull { (json.opt(it) as? String)?.takeIf(String::isNotBlank) }.orEmpty()
            }
        } catch (_: Exception) {
            result.body.trim().take(300)
        }
        val hint = when (result.status) {
            401, 403 -> " (confira a chave de API)"
            404, 410 -> " (confira a URL base e o nome do modelo)"
            429 -> " (limite de uso ou saldo)"
            else -> ""
        }
        return "HTTP ${result.status}$hint${if (detail.isNotBlank()) ": $detail" else ""}"
    }
}
