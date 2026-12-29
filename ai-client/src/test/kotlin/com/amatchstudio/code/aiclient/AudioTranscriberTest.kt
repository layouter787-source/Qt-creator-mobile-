package com.amatchstudio.code.aiclient

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioTranscriberTest {
    private fun provider(base: String, key: String = "k-1", format: ApiFormat = ApiFormat.OPENAI_COMPATIBLE) = ProviderConfig("p", "Serviço", base, format, "m", key)

    private fun serve(vararg answers: Pair<Int, String>, block: (String, List<String>) -> Unit) {
        val seen = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/audio/transcriptions") { exchange ->
            seen += exchange.requestHeaders.getFirst("Authorization") + "\n" + exchange.requestBody.readBytes().toString(Charsets.ISO_8859_1)
            val (status, text) = answers[minOf(seen.size, answers.size) - 1]
            exchange.sendResponseHeaders(status, text.toByteArray().size.toLong()); exchange.responseBody.use { it.write(text.toByteArray()) }
        }
        server.start()
        try { block("http://127.0.0.1:${server.address.port}/v1", seen) } finally { server.stop(0) }
    }

    @Test
    fun `only services known to transcribe receive the voice`() {
        assertEquals("whisper-large-v3-turbo", AudioTranscriber.modelFor(provider("https://api.groq.com/openai/v1")))
        assertEquals("gpt-4o-mini-transcribe", AudioTranscriber.modelFor(provider("https://api.openai.com/v1")))
        listOf("https://integrate.api.nvidia.com/v1", "http://api.openai.com/v1", "https://api.openai.com.exemplo.com/v1", "").forEach { assertNull(AudioTranscriber.modelFor(provider(it)), it) }
        assertNull(AudioTranscriber.modelFor(provider("https://api.openai.com/v1", key = "")))
    }

    @Test
    fun `a phrase goes out as WAV and comes back as text`() = serve(200 to """{"text":" Olá, mundo. "}""") { base, seen ->
        assertEquals("Olá, mundo.", AudioTranscriber(provider("https://api.groq.com/openai/v1"), "pt-PT", base).transcribe(FloatArray(1600)))
        val request = seen.single()
        assertTrue(request.startsWith("Bearer k-1\n"))
        assertTrue("name=\"language\"\r\n\r\npt\r\n" in request)
        assertTrue("name=\"model\"\r\n\r\nwhisper-large-v3-turbo\r\n" in request)
        assertTrue("RIFF" in request && "WAVEfmt " in request)
    }

    @Test
    fun `a busy service gets a second chance and a refused key does not`() {
        serve(503 to "", 200 to """{"text":"sim"}""") { base, seen ->
            assertEquals("sim", AudioTranscriber(provider("https://api.groq.com/openai/v1"), "pt", base).transcribe(FloatArray(10)))
            assertEquals(2, seen.size)
        }
        serve(401 to "{}") { base, seen ->
            assertEquals(401, assertFailsWith<AiException> { AudioTranscriber(provider("https://api.groq.com/openai/v1"), "pt", base).transcribe(FloatArray(10)) }.status)
            assertEquals(1, seen.size)
        }
    }

    @Test
    fun `the WAV header matches the samples`() {
        val wav = AudioTranscriber.wav(floatArrayOf(0f, 1f, -1f, 2f))
        assertEquals(52, wav.size)
        assertEquals(8, wav[40].toInt())
        assertEquals(listOf<Byte>(0, 0, -1, 127, 1, -128, -1, 127), wav.drop(44))
    }
}
