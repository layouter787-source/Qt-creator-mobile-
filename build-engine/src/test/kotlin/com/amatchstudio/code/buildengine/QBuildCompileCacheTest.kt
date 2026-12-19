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

    @Test
    fun `task state persists across cache instances and validates outputs and configuration inputs`() {
        val root = Files.createTempDirectory("amatch-incremental-state").toFile()
        val settings = File(root, "settings.gradle.kts").apply { writeText("rootProject.name = \"One\"") }
        val source = File(root, "src/Main.kt").apply { parentFile.mkdirs(); writeText("class Main") }
        val output = File(root, "build/classes/Main.class").apply {
            parentFile.mkdirs()
            writeText("compiled-class")
        }
        val cacheRoot = File(root, ".amatch/build-cache")
        val firstCache = QBuildCompileCache(cacheRoot)
        val fingerprint = firstCache.fingerprint(listOf("kotlin", "compiler-options=-jvm-target 17"),
            ProjectBuildInputs.collect(root))
        firstCache.markTaskSuccessful("apk:debug", fingerprint, listOf(output))

        val afterRestart = QBuildCompileCache(cacheRoot)
        assertTrue(afterRestart.isTaskUpToDate("apk:debug", fingerprint, listOf(output)))

        settings.writeText("rootProject.name = \"Two\"")
        val changedConfiguration = afterRestart.fingerprint(listOf("kotlin", "compiler-options=-jvm-target 17"),
            ProjectBuildInputs.collect(root))
        assertFalse(afterRestart.isTaskUpToDate("apk:debug", changedConfiguration, listOf(output)))

        settings.writeText("rootProject.name = \"One\"")
        output.writeText("tampered-class")
        val restoredFingerprint = afterRestart.fingerprint(listOf("kotlin", "compiler-options=-jvm-target 17"),
            ProjectBuildInputs.collect(root))
        assertFalse(afterRestart.isTaskUpToDate("apk:debug", restoredFingerprint, listOf(output)))
    }

    @Test
    fun `project fingerprint includes Gradle dependency and native build configuration but excludes outputs`() {
        val root = Files.createTempDirectory("amatch-project-inputs").toFile()
        val gradleConfig = File(root, "build.gradle.kts").apply { writeText("plugins { id(\"java\") }") }
        val gradleSettings = File(root, "settings.gradle.kts").apply { writeText("include(\":app\")") }
        val dependencies = File(root, "gradle/libs.versions.toml").apply {
            parentFile.mkdirs()
            writeText("[versions]\\nandroid = \"1\"")
        }
        val cmake = File(root, "src/main/cpp/CMakeLists.txt").apply {
            parentFile.mkdirs()
            writeText("project(app)")
        }
        File(root, "build/generated/ignored.kt").apply { parentFile.mkdirs(); writeText("generated") }
        File(root, ".amatch/build-cache/state").apply { parentFile.mkdirs(); writeText("cache") }

        val files = ProjectBuildInputs.collect(root)
        assertTrue(gradleConfig in files)
        assertTrue(gradleSettings in files)
        assertTrue(dependencies in files)
        assertTrue(cmake in files)
        assertFalse(files.any { it.path.contains("/build/") })
        assertFalse(files.any { it.path.contains("/.amatch/") })
    }
}
