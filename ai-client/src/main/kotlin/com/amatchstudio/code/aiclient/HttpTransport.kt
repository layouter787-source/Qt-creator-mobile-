package com.amatchstudio.code.aiclient

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class HttpResult(val status: Int, val body: String)

/**
 * Camada HTTP minima, trocavel nos testes. Se [onLine] != null e a resposta for 2xx, cada linha
 * do corpo e entregue a [onLine] conforme chega (streaming) e `body` volta vazio; caso contrario
 * o corpo inteiro volta em `body`.
 */
interface HttpTransport {
    fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        onLine: ((String) -> Unit)?,
        shouldStop: () -> Boolean,
    ): HttpResult
}

class JavaHttpTransport(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 120_000,
) : HttpTransport {

    override fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        onLine: ((String) -> Unit)?,
        shouldStop: () -> Boolean,
    ): HttpResult {
        val connection = try {
            // Um servidor neste aparelho ou na rede de casa não se alcança através do proxy do Wi-Fi.
            val direct = EndpointPolicy.isLocalEndpoint(url)
            (if (direct) URL(url).openConnection(Proxy.NO_PROXY) else URL(url).openConnection()) as HttpURLConnection
        } catch (e: Exception) {
            throw AiException("URL inválida: $url")
        }
        if (isStopped(shouldStop)) {
            connection.disconnect()
            return HttpResult(499, "")
        }
        val finished = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val cancellationMonitor = Thread {
            while (!finished.get()) {
                if (isStopped(shouldStop)) {
                    if (finished.compareAndSet(false, true)) {
                        cancelled.set(true)
                        connection.disconnect()
                    }
                    break
                }
                try {
                    Thread.sleep(CANCEL_POLL_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply {
            name = "amatch-http-cancel"
            isDaemon = true
        }
        try {
            cancellationMonitor.start()
            connection.requestMethod = method
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (status in 200..299 && onLine != null) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        if (isStopped(shouldStop)) return HttpResult(499, "")
                        val line = reader.readLine() ?: break
                        onLine(line)
                    }
                }
                if (cancelled.get() || isStopped(shouldStop)) return HttpResult(499, "")
                return HttpResult(status, "")
            }
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (cancelled.get() || isStopped(shouldStop)) return HttpResult(499, "")
            return HttpResult(status, text)
        } catch (e: AiException) {
            throw e
        } catch (e: IOException) {
            if (cancelled.get() || isStopped(shouldStop)) return HttpResult(499, "")
            throw AiException("Falha de rede: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            finished.set(true)
            if (cancellationMonitor.isAlive) cancellationMonitor.interrupt()
            connection.disconnect()
        }
    }

    private companion object {
        const val CANCEL_POLL_INTERVAL_MS = 50L
    }

    private fun isStopped(shouldStop: () -> Boolean): Boolean =
        runCatching(shouldStop).getOrDefault(true)
}
