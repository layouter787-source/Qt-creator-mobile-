package com.amatchstudio.code.buildengine

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArchiveSafetyTest {

    private fun zipOf(vararg entries: Pair<String, String>): File {
        val bytes = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { zip ->
                entries.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        return Files.createTempFile("safety", ".zip").toFile().also { it.writeBytes(bytes); it.deleteOnExit() }
    }

    @Test
    fun `zip com entrada normal extrai dentro do destino`() {
        val target = Files.createTempDirectory("zip-ok").toFile()
        ZipArchiveExtractor().extract(zipOf("bin/tool" to "x"), target)
        assertEquals("x", File(target, "bin/tool").readText())
    }

    @Test
    fun `zip-slip e recusado e nada e escrito fora do destino`() {
        val parent = Files.createTempDirectory("zip-slip").toFile()
        val target = File(parent, "target").apply { mkdirs() }
        assertFailsWith<BuildEngineException> {
            ZipArchiveExtractor().extract(zipOf("../evil.txt" to "pwned"), target)
        }
        assertFalse(File(parent, "evil.txt").exists())
    }

    @Test
    fun `Content-Range so e aceito quando comeca no offset pedido`() {
        assertTrue(RangeValidation.startsAt("bytes 100-999/1000", 100))
        assertFalse(RangeValidation.startsAt("bytes 0-999/1000", 100))
        assertFalse(RangeValidation.startsAt(null, 100))
        assertFalse(RangeValidation.startsAt("lixo", 100))
    }
}
