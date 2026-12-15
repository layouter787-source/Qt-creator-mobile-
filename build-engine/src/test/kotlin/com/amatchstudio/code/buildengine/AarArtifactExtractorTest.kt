package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AarArtifactExtractorTest {
    @Test
    fun `preserves bytecode resources assets manifest rules and JNI libraries`() {
        val temp = Files.createTempDirectory("qbuild-aar").toFile()
        val aar = File(temp, "library.aar")
        ZipOutputStream(aar.outputStream()).use { zip ->
            fun entry(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
            entry("classes.jar", "main-bytecode")
            entry("libs/helper.jar", "helper-bytecode")
            entry("res/values/strings.xml", "<resources/>")
            entry("assets/config.json", "{}")
            entry("jni/arm64-v8a/libsample.so", "native")
            entry("AndroidManifest.xml", "<manifest/>")
            entry("consumer-rules.pro", "-keep class sample.** { *; }")
            entry("proguard.txt", "-dontwarn sample.**")
        }

        val contents = AarArtifactExtractor.extract(aar, File(temp, "extracted"))

        assertEquals(2, contents.classJars.size)
        assertNotNull(contents.resourcesDirectory)
        assertNotNull(contents.assetsDirectory)
        assertNotNull(contents.manifestFile)
        assertNotNull(contents.consumerRulesFile)
        assertNotNull(contents.proguardRulesFile)
        assertEquals(1, contents.jniLibraries["arm64-v8a"]?.size)
        assertTrue(File(contents.resourcesDirectory, "values/strings.xml").isFile)
        assertTrue(File(contents.assetsDirectory, "config.json").isFile)
    }
}
