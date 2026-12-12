package com.qtcreatormobile.buildengine

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HttpDownloaderTest {
    @Test
    fun `retries an interrupted response and resumes from the last received byte`() {
        val tempDir = Files.createTempDirectory("qtcm-http-download-test").toFile()
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
        val requests = AtomicInteger()
        val resumedAt = java.util.concurrent.atomic.AtomicLong(-1L)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/jdk.zip") { exchange ->
            val attempt = requests.incrementAndGet()
            val range = exchange.requestHeaders.getFirst("Range")
            if (attempt == 1) {
                exchange.responseHeaders.add("Content-Type", "application/zip")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { output ->
                    output.write(payload, 0, payload.size / 3)
                    output.flush()
                }
            } else {
                val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toLongOrNull() ?: -1L
                resumedAt.set(start)
                val remaining = payload.size - start.toInt()
                exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                exchange.sendResponseHeaders(206, remaining.toLong())
                exchange.responseBody.use { output ->
                    output.write(payload, start.toInt(), remaining)
                }
            }
        }
        server.start()

        try {
            val destination = File(tempDir, "jdk.zip")
            HttpDownloader().download(
                "http://127.0.0.1:${server.address.port}/jdk.zip",
                destination,
                DownloadProgressListener {},
            )

            assertContentEquals(payload, destination.readBytes())
            assertEquals(2, requests.get(), "A second HTTP request should resume the partial file.")
            assertEquals((payload.size / 3).toLong(), resumedAt.get())
            assertTrue(File(tempDir, "jdk.zip.source").isFile)
            assertTrue(!File(tempDir, "jdk.zip.part").exists())
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `restarts from zero when server ignores the range request`() {
        val tempDir = Files.createTempDirectory("qtcm-http-range-test").toFile()
        val payload = "fresh complete archive".toByteArray()
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/asset.zip") { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()

        try {
            val destination = File(tempDir, "asset.zip")
            val partial = File(tempDir, "asset.zip.part")
            partial.writeBytes("old-prefix".toByteArray())
            File(tempDir, "asset.zip.part.source").writeText("http://127.0.0.1:${server.address.port}/asset.zip")

            HttpDownloader().download(
                "http://127.0.0.1:${server.address.port}/asset.zip",
                destination,
                DownloadProgressListener {},
            )

            assertContentEquals(payload, destination.readBytes())
            assertEquals(1, requests.get())
            assertTrue(!partial.exists())
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }
}
