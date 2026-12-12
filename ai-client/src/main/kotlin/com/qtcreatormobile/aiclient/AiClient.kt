package com.qtcreatormobile.aiclient

import org.json.JSONArray
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Monta a URL base removendo sufixos que o usuario costuma colar junto (ex.: /chat/completions). */
internal fun normalizeBase(baseUrl: String): String {
    var base = baseUrl.trim().trimEnd('/')
    var changed = true
    while (changed) {
        changed = false
        for (suffix in listOf("/chat/completions", "/messages", "/models", "/responses")) {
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
        val text = when (format) {
            ApiFormat.OPENAI_COMPATIBLE ->
                json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content", "")
            ApiFormat.ANTHROPIC ->
                if (json.optString("type") == "content_block_delta") json.optJSONObject("delta")?.optString("text", "") else null
        }
        return text?.takeIf { it.isNotEmpty() }
    }

    /** Para gateways que ignoram `stream` e devolvem um JSON comum. */
    fun fallback(): String? {
        val body = raw.toString().trim()
        if (body.isEmpty()) return null
        return try {
            val json = JSONObject(body)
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

/** Cliente de chat para um provedor. Uma instancia por requisicao e suficiente. */
class AiClient(
    private val config: ProviderConfig,
    private val transport: HttpTransport = JavaHttpTransport(),
) {

    private fun base(): String {
        val base = normalizeBase(config.baseUrl)
        if (!(base.startsWith("https://") || base.startsWith("http://"))) {
            throw AiException("A URL base precisa começar com https:// (ou http://).")
        }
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

    internal fun chatBody(messages: List<ChatMessage>, maxTokens: Int): String {
        val json = JSONObject()
        json.put("model", config.model.trim())
        json.put("stream", true)
        when (config.format) {
            ApiFormat.OPENAI_COMPATIBLE -> {
                json.put("messages", JSONArray(messages.map { JSONObject().put("role", it.role).put("content", it.content) }))
            }
            ApiFormat.ANTHROPIC -> {
                json.put("max_tokens", maxTokens)
                val system = messages.filter { it.role == ChatMessage.SYSTEM }.joinToString("\n\n") { it.content }
                if (system.isNotBlank()) json.put("system", system)
                json.put(
                    "messages",
                    JSONArray(messages.filter { it.role != ChatMessage.SYSTEM }.map { JSONObject().put("role", it.role).put("content", it.content) }),
                )
            }
        }
        return json.toString()
    }

    /** Envia a conversa e entrega o texto aos poucos em [onDelta]. Devolve a resposta completa. */
    private fun supportsOpenAiResponsesWebSocket(): Boolean {
        if (config.format != ApiFormat.OPENAI_COMPATIBLE || transport !is JavaHttpTransport) return false
        return runCatching { URI(base()).host.equals("api.openai.com", ignoreCase = true) }.getOrDefault(false)
    }

    private fun chatWithOpenAiResponsesWebSocket(
        messages: List<ChatMessage>,
        maxTokens: Int,
        shouldStop: () -> Boolean,
        onDelta: (String) -> Unit,
    ): String {
        if (config.apiKey.isBlank()) throw AiException("Adiciona a chave de API OpenAI nas configurações.")
        val instructions = messages.filter { it.role == ChatMessage.SYSTEM }.joinToString("\n\n") { it.content }
        val input = JSONArray(
            messages.filter { it.role != ChatMessage.SYSTEM }.map { message ->
                JSONObject()
                    .put("role", message.role)
                    .put("content", message.content)
            },
        )
        val create = JSONObject()
            .put("type", "response.create")
            .put("stream_id", "qtcm-agent")
            .put("model", config.model.trim())
            .put("store", false)
            .put("max_output_tokens", maxTokens)
            .put("input", input)
        if (instructions.isNotBlank()) create.put("instructions", instructions)

        val endpoint = base()
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/responses"
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer " + config.apiKey.trim())
            .header("Accept", "application/json")
            .build()

        val finished = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val failure = AtomicReference<String?>(null)
        val full = StringBuffer()
        val client = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()

        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!webSocket.send(create.toString())) {
                    failure.set("Não foi possível enviar response.create pelo WebSocket.")
                    finished.countDown()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val event = JSONObject(text)
                    when (event.optString("type")) {
                        "response.output_text.delta" -> {
                            val delta = event.optString("delta")
                            if (delta.isNotEmpty()) {
                                full.append(delta)
                                onDelta(delta)
                            }
                        }
                        "response.completed" -> {
                            completed.set(true)
                            finished.countDown()
                        }
                        "response.failed", "response.incomplete", "error" -> {
                            val responseError = event.optJSONObject("response")?.optJSONObject("error")
                            val message = event.optJSONObject("error")?.optString("message")
                                ?: responseError?.optString("message")
                                ?: event.optString("message", event.optString("type"))
                            failure.set(message.ifBlank { "A resposta terminou sem conclusão." })
                            finished.countDown()
                        }
                    }
                } catch (error: Exception) {
                    failure.set("Evento WebSocket inválido: " + (error.message ?: error.javaClass.simpleName))
                    finished.countDown()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val status = response?.code?.let { " HTTP " + it } ?: ""
                failure.compareAndSet(null, "Falha no WebSocket OpenAI$status: " + (t.message ?: t.javaClass.simpleName))
                finished.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!completed.get() && failure.get() == null) {
                    failure.set("WebSocket fechado antes da conclusão (código $code).")
                }
                finished.countDown()
            }
        })

        val startedAt = System.nanoTime()
        try {
            while (!finished.await(100, TimeUnit.MILLISECONDS)) {
                if (shouldStop()) {
                    socket.cancel()
                    return full.toString()
                }
                if (TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - startedAt) > 240) {
                    socket.cancel()
                    throw AiException("Tempo limite excedido na resposta WebSocket OpenAI.")
                }
            }
            if (shouldStop()) return full.toString()
            failure.get()?.let { throw AiException(it) }
            if (!completed.get()) throw AiException("O WebSocket fechou antes de receber response.completed.")
            return full.toString()
        } catch (interrupted: InterruptedException) {
            socket.cancel()
            Thread.currentThread().interrupt()
            throw AiException("A ligação WebSocket foi interrompida.")
        } finally {
            socket.close(1000, "turn complete")
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    fun chat(
        messages: List<ChatMessage>,
        maxTokens: Int = 4096,
        shouldStop: () -> Boolean = { false },
        onDelta: (String) -> Unit,
    ): String {
        if (config.model.isBlank()) throw AiException("Escolha um modelo nas configurações do provedor.")
        // Official OpenAI API supports Responses WebSocket mode. Other OpenAI-compatible gateways
        // and Anthropic endpoints keep their own compatible transports until they expose WS APIs.
        if (supportsOpenAiResponsesWebSocket()) {
            return chatWithOpenAiResponsesWebSocket(messages, maxTokens, shouldStop, onDelta)
        }
        val parser = DeltaParser(config.format)
        val full = StringBuilder()
        val result = transport.send(
            "POST", chatUrl(), headers(), chatBody(messages, maxTokens),
            onLine = { line -> parser.accept(line)?.let { full.append(it); onDelta(it) } },
            shouldStop = shouldStop,
        )
        if (result.status == 499) return full.toString()
        if (result.status !in 200..299) throw AiException(errorMessage(result), result.status)
        parser.error?.let { throw AiException(it) }
        if (full.isEmpty()) {
            parser.fallback()?.let { full.append(it); onDelta(it) }
        }
        return full.toString()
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

    internal fun errorMessage(result: HttpResult): String {
        val detail = try {
            val json = JSONObject(result.body)
            when (val err = json.opt("error")) {
                is JSONObject -> err.optString("message")
                is String -> err
                else -> json.optString("message")
            }
        } catch (_: Exception) {
            result.body.trim().take(300)
        }
        val hint = when (result.status) {
            401, 403 -> " (confira a chave de API)"
            404 -> " (confira a URL base e o nome do modelo)"
            429 -> " (limite de uso ou saldo)"
            else -> ""
        }
        return "HTTP ${result.status}$hint${if (detail.isNotBlank()) ": $detail" else ""}"
    }
}
