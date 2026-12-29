package com.amatchstudio.code.aiclient

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Transcreve frases num serviço de voz, com a chave que a pessoa já tem para o chat. */
class AudioTranscriber(private val config: ProviderConfig, private val language: String, private val baseUrl: String = config.baseUrl) {
    private val model = modelFor(config) ?: throw AiException("${config.name} não tem transcrição de voz.")
    @Volatile private var connection: HttpURLConnection? = null

    /** Amostras de 16 kHz entre -1 e 1. Uma falha passageira tem uma segunda tentativa: perder uma frase obriga a repeti-la. */
    fun transcribe(samples: FloatArray): String {
        val audio = wav(samples)
        return try {
            send(audio)
        } catch (failure: AiException) {
            if (failure.status != null && failure.status != 429 && failure.status < 500) throw failure
            Thread.sleep(1_200)
            send(audio)
        }
    }

    fun cancel() { connection?.disconnect() }

    private fun send(audio: ByteArray): String {
        val boundary = "amatch-${System.nanoTime()}"
        val body = ByteArrayOutputStream().apply {
            fun line(text: String) = write((text + "\r\n").toByteArray())
            fun field(name: String, value: String) { line("--$boundary"); line("Content-Disposition: form-data; name=\"$name\""); line(""); line(value) }
            field("model", model)
            field("language", language.substringBefore('-').lowercase())
            field("response_format", "json")
            field("temperature", "0")
            field("prompt", TERMS)
            line("--$boundary"); line("Content-Disposition: form-data; name=\"file\"; filename=\"voz.wav\""); line("Content-Type: audio/wav"); line("")
            write(audio); line(""); line("--$boundary--")
        }.toByteArray()
        val request = URL(baseUrl.trimEnd('/') + "/audio/transcriptions").openConnection() as HttpURLConnection
        connection = request
        try {
            request.requestMethod = "POST"
            request.connectTimeout = 15_000
            request.readTimeout = 45_000
            request.doOutput = true
            request.setFixedLengthStreamingMode(body.size)
            request.setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            request.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            request.outputStream.use { it.write(body) }
            val status = request.responseCode
            val answer = (if (status in 200..299) request.inputStream else request.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status !in 200..299) throw AiException(
                when (status) {
                    401, 403 -> "${config.name} recusou a chave para transcrever voz."
                    429 -> "${config.name} atingiu o limite de pedidos ou de saldo."
                    else -> "A transcrição falhou (HTTP $status): " + (runCatching { JSONObject(answer).getJSONObject("error").getString("message") }.getOrNull() ?: "sem detalhes")
                }, status,
            )
            return JSONObject(answer).optString("text").trim()
        } catch (failure: AiException) {
            throw failure
        } catch (failure: Exception) {
            throw AiException("Sem ligação a ${config.name}: ${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            request.disconnect()
            connection = null
        }
    }

    companion object {
        /** Ajuda o modelo a escrever estas palavras como os programadores as escrevem. */
        private const val TERMS = "commit, push, pull request, branch, merge, build, debug, log, Gradle, Kotlin, Java, Python, C++, API, JSON, APK, AAB, Android, Compose, GitHub, Claude Code"

        /** Só os serviços que se sabe terem esta API; a voz não é enviada a mais nenhum. */
        fun modelFor(config: ProviderConfig): String? {
            if (config.apiKey.isBlank() || config.format != ApiFormat.OPENAI_COMPATIBLE) return null
            val address = runCatching { URI(config.baseUrl.trim()) }.getOrNull()?.takeIf { it.scheme.equals("https", ignoreCase = true) } ?: return null
            return when (address.host?.lowercase()) {
                "api.openai.com" -> "gpt-4o-mini-transcribe"
                "api.groq.com" -> "whisper-large-v3-turbo"
                else -> null
            }
        }

        fun wav(samples: FloatArray, rate: Int = 16_000): ByteArray = ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples.size * 2); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(samples.size * 2)
            samples.forEach { putShort((it.coerceIn(-1f, 1f) * 32_767).toInt().toShort()) }
        }.array()
    }
}
