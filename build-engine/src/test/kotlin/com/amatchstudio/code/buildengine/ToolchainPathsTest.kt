package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToolchainPathsTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() { tempDir = Files.createTempDirectory("amatch-paths-test").toFile() }

    @AfterTest
    fun tearDown() { tempDir.deleteRecursively() }

    @Test
    fun `paths follow the layout used by the installers`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        assertTrue(paths.clang.path.endsWith("cpp/usr/bin/clang"))
        assertTrue(paths.sysroot.path.endsWith("cpp/sysroot"))
        assertTrue(paths.javac.path.endsWith("java/${PackagingLayout.JAVAC_BINARY}"))
        assertTrue(paths.java.path.endsWith("java/${PackagingLayout.JAVA_BINARY}"))
        assertTrue(paths.keytool.path.endsWith("java/${PackagingLayout.KEYTOOL_BINARY}"))
        assertTrue(paths.jvmLibrary.path.endsWith("java/${PackagingLayout.JVM_LIBRARY}"))
        assertTrue(paths.kotlinCompilerJar.path.endsWith("kotlin/lib/kotlin-compiler.jar"))
        assertTrue(paths.kotlinPreloaderJar.path.endsWith("kotlin/lib/kotlin-preloader.jar"))
        assertTrue(paths.aapt2.path.endsWith("packaging/bin/aapt2"))
        assertTrue(paths.d8Jar.path.endsWith("packaging/lib/d8.jar"))
        assertTrue(paths.apksignerJar.path.endsWith("packaging/lib/apksigner.jar"))
        assertTrue(paths.androidJar.path.endsWith("packaging/android.jar"))
    }

    @Test
    fun `main validation paths agree with ToolchainLayout`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        assertEquals(File(paths.cppDir, ToolchainLayout.mainBinaryNameFor(Language.CPP)), paths.clang)
        assertEquals(File(paths.javaDir, ToolchainLayout.mainBinaryNameFor(Language.JAVA)), paths.java)
        assertEquals(File(paths.kotlinDir, ToolchainLayout.mainBinaryNameFor(Language.KOTLIN)), paths.kotlinCompilerJar)
    }
}
