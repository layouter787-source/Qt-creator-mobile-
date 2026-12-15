package com.amatchstudio.code.aiclient

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Transcrição de gravações do microfone pela API oficial de áudio da OpenAI. */
class OpenAiAudioTranscriber(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 120_000,
) {
    fun transcribe(config: ProviderConfig, audio: ByteArray, fileName: String = "voice.m4a"): String {
        if (audio.isEmpty()) throw AiException("A gravação está vazia.")
        if (audio.size > 24 * 1024 * 1024) throw AiException("A gravação excede o limite de 24 MB.")
        if (config.format != ApiFormat.OPENAI_COMPATIBLE || config.apiKey.isBlank()) {
            throw AiException("A transcrição de voz exige uma chave API OpenAI configurada.")
        }
        val base = normalizeBase(config.baseUrl)
        val host = runCatching { URL(base).host.lowercase() }.getOrDefault("")
        if (host != "api.openai.com") {
            throw AiException("A transcrição nativa está disponível apenas com https://api.openai.com/v1.")
        }

        val boundary = "----amatchVoice${System.nanoTime()}"
        val connection = URL("$base/audio/transcriptions").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setRequestProperty("Accept", "application/json")
            DataOutputStream(connection.outputStream).use { output ->
                fun field(name: String, value: String) {
                    output.writeBytes("--$boundary\r\n")
                    output.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    output.write(value.toByteArray(Charsets.UTF_8))
                    output.writeBytes("\r\n")
                }
                field("model", "gpt-transcribe")
                field("language", "pt")
                field("response_format", "json")
                output.writeBytes("--$boundary\r\n")
                output.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n")
                output.writeBytes("Content-Type: audio/mp4\r\n\r\n")
                output.write(audio)
                output.writeBytes("\r\n--$boundary--\r\n")
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { input ->
                val buffer = ByteArrayOutputStream()
                input.copyTo(buffer)
                buffer.toString(Charsets.UTF_8.name())
            }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(response).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
                throw AiException("Falha na transcrição (HTTP $status)${if (detail.isNotBlank()) ": $detail" else ""}", status)
            }
            val transcript = runCatching { JSONObject(response).optString("text").trim() }.getOrDefault("")
            if (transcript.isBlank()) throw AiException("O serviço não reconheceu palavras nesta gravação.")
            return transcript
        } catch (error: AiException) {
            throw error
        } catch (error: Exception) {
            throw AiException("Não foi possível transcrever o áudio: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }
}
