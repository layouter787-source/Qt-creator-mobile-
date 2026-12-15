package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidJansiNativeSanitizerTest {
    private val nativeEntry =
        "org/fusesource/jansi/internal/native/Linux/arm64/libjansi.so"

    private fun createJar(path: File, entries: Map<String, String>) {
        path.parentFile?.mkdirs()
        ZipOutputStream(path.outputStream()).use { output ->
            entries.forEach { (name, value) ->
                output.putNextEntry(ZipEntry(name))
                output.write(value.toByteArray())
                output.closeEntry()
            }
        }
    }

    @Test
    fun removesOnlyIncompatibleNativeResourceAndPreservesJavaClasses() {
        val root = Files.createTempDirectory("amatch-jansi").toFile()
        try {
            val jar = File(root, "lib/jansi-2.4.0.jar")
            createJar(
                jar,
                mapOf(
                    nativeEntry to "glibc-linked-native",
                    "org/fusesource/jansi/AnsiConsole.class" to "class-bytes",
                    "org/fusesource/jansi/internal/native/Linux/x86_64/libjansi.so" to "other-architecture",
                    "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\n",
                ),
            )

            val changed = AndroidJansiNativeSanitizer.sanitize(root)

            assertEquals(listOf(jar), changed)
            ZipFile(jar).use { zip ->
                assertEquals(null, zip.getEntry(nativeEntry))
                assertEquals(
                    "class-bytes",
                    zip.getInputStream(zip.getEntry("org/fusesource/jansi/AnsiConsole.class")).bufferedReader().readText(),
                )
                assertEquals(
                    "other-architecture",
                    zip.getInputStream(zip.getEntry("org/fusesource/jansi/internal/native/Linux/x86_64/libjansi.so")).bufferedReader().readText(),
                )
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun leavesJarsWithoutIncompatibleResourceByteForByteUnchanged() {
        val root = Files.createTempDirectory("amatch-jansi-noop").toFile()
        try {
            val jar = File(root, "lib/another-library.jar")
            createJar(jar, mapOf("example/Keep.class" to "keep"))
            val before = jar.readBytes()

            val changed = AndroidJansiNativeSanitizer.sanitize(root)

            assertTrue(changed.isEmpty())
            assertFalse(changed.contains(jar))
            assertTrue(before.contentEquals(jar.readBytes()))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun returnsEmptyWhenKotlinToolchainFolderDoesNotExist() {
        val root = Files.createTempDirectory("amatch-jansi-missing").toFile()
        try {
            assertTrue(AndroidJansiNativeSanitizer.sanitize(File(root, "not-installed")).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }
}