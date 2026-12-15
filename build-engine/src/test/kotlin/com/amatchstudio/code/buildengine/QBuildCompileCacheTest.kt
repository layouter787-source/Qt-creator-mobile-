package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QBuildCompileCacheTest {
    @Test
    fun `fingerprint changes when source or classpath contents change`() {
        val root = Files.createTempDirectory("qbuild-cache").toFile()
        val source = File(root, "Main.kt").apply { writeText("class Main") }
        val library = File(root, "dependency.jar").apply { writeText("version-one") }
        val cache = QBuildCompileCache(File(root, "build"))
        val first = cache.fingerprint(listOf("kotlin-2.5"), listOf(source, library))

        library.writeText("version-two")
        val second = cache.fingerprint(listOf("kotlin-2.5"), listOf(source, library))
        assertFalse(first == second)

        source.writeText("class Main { val value = 2 }")
        val third = cache.fingerprint(listOf("kotlin-2.5"), listOf(source, library))
        assertFalse(second == third)
    }

    @Test
    fun `only successful cached outputs are considered up to date`() {
        val root = Files.createTempDirectory("qbuild-cache-marker").toFile()
        val build = File(root, "build")
        val output = File(build, "app/classes").apply { mkdirs() }
        val cache = QBuildCompileCache(build)

        assertFalse(cache.isUpToDate("app", "abc123", output))
        cache.markSuccessful("app", "abc123")
        assertTrue(cache.isUpToDate("app", "abc123", output))
        assertFalse(cache.isUpToDate("app", "different", output))
        cache.invalidate("app")
        assertFalse(cache.isUpToDate("app", "abc123", output))
    }
}
