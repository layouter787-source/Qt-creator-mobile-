package com.amatchstudio.code.buildengine

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HttpDownloaderTest {

    private data class RequestHeaders(
        val acceptEncoding: String?,
        val range: String?,
    )

    @Test
    fun `resumes an interrupted download using the same identity encoded byte representation`() {
        val payload = ByteArray(512 * 1024) { index ->
            ((index * 31 + index / 7) and 0xff).toByte()
        }
        val requests = CopyOnWriteArrayList<RequestHeaders>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/toolchain.zip") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            requests += RequestHeaders(
                acceptEncoding = exchange.requestHeaders.getFirst("Accept-Encoding"),
                range = range,
            )

            val requestedOffset = range
                ?.removePrefix("bytes=")
                ?.substringBefore('-')
                ?.toIntOrNull()

            if (requestedOffset == null) {
                // Simulate a connection that dies after a valid prefix. The
                // Content-Length still describes the full response so the
                // downloader must retry and resume from the saved byte count.
                exchange.sendResponseHeaders(200, payload.size.toLong())
                runCatching {
                    exchange.responseBody.use { output ->
                        output.write(payload, 0, payload.size / 4)
                    }
                }
            } else {
                check(requestedOffset in 1 until payload.size)
                val remaining = payload.copyOfRange(requestedOffset, payload.size)
                exchange.responseHeaders.set(
                    "Content-Range",
                    "bytes $requestedOffset-${payload.lastIndex}/${payload.size}",
                )
                exchange.sendResponseHeaders(206, remaining.size.toLong())
                exchange.responseBody.use { output -> output.write(remaining) }
            }
        }

        val tempDir = Files.createTempDirectory("amatch-http-downloader-test").toFile()
        try {
            server.start()
            val destination = File(tempDir, "toolchain.zip")
            val url = "http://127.0.0.1:${server.address.port}/toolchain.zip"

            HttpDownloader().download(url, destination, DownloadProgressListener {})

            assertContentEquals(payload, destination.readBytes())
            assertTrue(requests.size >= 2, "O teste precisava exercitar pelo menos uma retoma HTTP.")
            assertTrue(
                requests.all { it.acceptEncoding.equals("identity", ignoreCase = true) },
                "Todos os pedidos devem desativar a compressão HTTP para preservar os offsets de Range.",
            )
            assertTrue(
                requests.drop(1).any { it.range?.startsWith("bytes=") == true },
                "A segunda tentativa deve retomar com Range, e não reiniciar silenciosamente.",
            )
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `discards legacy partials before the first identity encoded request`() {
        val payload = ByteArray(64 * 1024) { index -> (index * 13).toByte() }
        val ranges = CopyOnWriteArrayList<String?>()
        val encodings = CopyOnWriteArrayList<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/legacy.zip") { exchange ->
            ranges += exchange.requestHeaders.getFirst("Range")
            encodings += exchange.requestHeaders.getFirst("Accept-Encoding")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { output -> output.write(payload) }
        }

        val tempDir = Files.createTempDirectory("amatch-http-legacy-partial-test").toFile()
        try {
            server.start()
            val destination = File(tempDir, "legacy.zip")
            val url = "http://127.0.0.1:${server.address.port}/legacy.zip"
            val partial = File(tempDir, destination.name + ".part")
            partial.writeBytes(byteArrayOf(0x1f, 0x00, 0x7f))
            File(tempDir, partial.name + ".source").writeText(url)

            HttpDownloader().download(url, destination, DownloadProgressListener {})

            assertContentEquals(payload, destination.readBytes())
            assertEquals(null, ranges.first(), "Um parcial legado não pode ser retomado.")
            assertTrue(encodings.first().equals("identity", ignoreCase = true))
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }
}
