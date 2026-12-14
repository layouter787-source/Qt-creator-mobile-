package com.qtcreatormobile.buildengine

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TarXzExtractorSafetyTest {

    private fun tarXz(vararg entries: Triple<String, String, Int>): File {
        val file = Files.createTempFile("safety", ".tar.xz").toFile().also { it.deleteOnExit() }
        TarArchiveOutputStream(XZCompressorOutputStream(file.outputStream())).use { tar ->
            for ((name, content, mode) in entries) {
                val bytes = content.toByteArray()
                val entry = TarArchiveEntry(name).apply { size = bytes.size.toLong(); this.mode = mode }
                tar.putArchiveEntry(entry)
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return file
    }

    @Test
    fun `entrada normal e extraida e o bit de execucao e preservado`() {
        val target = Files.createTempDirectory("tar-ok").toFile()
        TarXzExtractor().extract(tarXz(Triple("jdk/bin/java", "x", 493 /* 0755 */)), target)
        val java = File(target, "jdk/bin/java")
        assertEquals("x", java.readText())
        assertTrue(java.canExecute())
    }

    @Test
    fun `tar-slip e recusado e nada e escrito fora do destino`() {
        val parent = Files.createTempDirectory("tar-slip").toFile()
        val target = File(parent, "target").apply { mkdirs() }
        assertFailsWith<BuildEngineException> {
            TarXzExtractor().extract(tarXz(Triple("../evil.txt", "pwned", 420 /* 0644 */)), target)
        }
        assertFalse(File(parent, "evil.txt").exists())
    }
}
