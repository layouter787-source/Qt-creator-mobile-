package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NdkSysrootSwapTest {

    private val base = "ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/"

    private fun ndkZip(marker: String, complete: Boolean = true): File {
        val file = Files.createTempFile("ndk", ".zip").toFile().also { it.deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(path: String, text: String) {
                zip.putNextEntry(ZipEntry(base + path)); zip.write(text.toByteArray()); zip.closeEntry()
            }
            put("usr/include/stdio.h", marker)
            if (complete) {
                put("usr/include/android/native_activity.h", "na")
                put("usr/lib/aarch64-linux-android/21/libc.so", "libc")
            }
        }
        return file
    }

    @Test
    fun `segunda importacao substitui o sysroot e nao deixa backup`() {
        val parent = Files.createTempDirectory("ndk-swap").toFile()
        val sysroot = File(parent, "sysroot")
        val importer = NdkSysrootImporter()

        importer.importFromFile(ndkZip("v1"), sysroot)
        assertEquals("v1", File(sysroot, "usr/include/stdio.h").readText())

        importer.importFromFile(ndkZip("v2"), sysroot)
        assertEquals("v2", File(sysroot, "usr/include/stdio.h").readText())
        assertFalse(File(parent, "sysroot.old").exists())
        assertFalse(File(parent, "sysroot.importing").exists())
    }

    @Test
    fun `importacao invalida mantem o sysroot anterior intacto`() {
        val parent = Files.createTempDirectory("ndk-keep").toFile()
        val sysroot = File(parent, "sysroot")
        val importer = NdkSysrootImporter()
        importer.importFromFile(ndkZip("bom"), sysroot)

        assertFailsWith<BuildEngineException> { importer.importFromFile(ndkZip("ruim", complete = false), sysroot) }
        assertEquals("bom", File(sysroot, "usr/include/stdio.h").readText())
        assertFalse(File(parent, "sysroot.importing").exists())
    }

    @Test
    fun `backup deixado por troca interrompida e restaurado na proxima importacao`() {
        val parent = Files.createTempDirectory("ndk-recover").toFile()
        val sysroot = File(parent, "sysroot")
        // Estado de um app encerrado no meio da troca: so existe o backup.
        File(parent, "sysroot.old/usr/include").mkdirs()
        File(parent, "sysroot.old/usr/include/stdio.h").writeText("antigo")

        assertFailsWith<BuildEngineException> {
            NdkSysrootImporter().importFromFile(ndkZip("ruim", complete = false), sysroot)
        }
        assertTrue(sysroot.isDirectory)
        assertEquals("antigo", File(sysroot, "usr/include/stdio.h").readText())
    }
}
