package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ApkAssemblerTest {

    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("amatch-apk-assembler-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `adds new entries while preserving the original ones`() {
        val apkFile = File(tempDir, "app.apk")
        ZipOutputStream(apkFile.outputStream()).use { zip ->
            val manifest = "original manifest".toByteArray()
            val crc = CRC32().apply { update(manifest) }
            val manifestEntry = ZipEntry("AndroidManifest.xml").apply {
                method = ZipEntry.STORED
                size = manifest.size.toLong()
                compressedSize = manifest.size.toLong()
                this.crc = crc.value
            }
            zip.putNextEntry(manifestEntry)
            zip.write(manifest)
            zip.closeEntry()
        }

        val soFile = File(tempDir, "libapp.so").apply { writeText("fake native library bytes") }
        val dexFile = File(tempDir, "classes.dex").apply { writeText("fake dex bytes") }

        ApkAssembler.addEntries(
            apkFile.absolutePath,
            mapOf(
                "lib/arm64-v8a/libapp.so" to soFile.absolutePath,
                "classes.dex" to dexFile.absolutePath,
            ),
        )

        ZipFile(apkFile).use { zip ->
            val manifestEntry = zip.getEntry("AndroidManifest.xml")
            assertEquals(ZipEntry.STORED, manifestEntry.method, "AAPT2 manifest must remain uncompressed")
            assertEquals("original manifest", zip.getInputStream(manifestEntry).bufferedReader().readText())

            val soEntry = zip.getEntry("lib/arm64-v8a/libapp.so")
            assertEquals(ZipEntry.STORED, soEntry.method, "Native libraries must be stored, not deflated")
            assertEquals("fake native library bytes", zip.getInputStream(soEntry).bufferedReader().readText())

            val dexEntry = zip.getEntry("classes.dex")
            assertEquals(ZipEntry.STORED, dexEntry.method, "DEX should be stored for direct platform access")
            assertEquals("fake dex bytes", zip.getInputStream(dexEntry).bufferedReader().readText())
        }
    }
}
