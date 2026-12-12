package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NdkRuntimeLibrariesInstallerTest {

    @Test
    fun `installs missing static runtime archives once`() {
        val root = Files.createTempDirectory("qtcm-ndk-runtime").toFile()
        try {
            var calls = 0
            val packageInstaller = object : ToolchainInstaller {
                override fun install(installRootDir: File) {
                    calls++
                    val lib = File(installRootDir, "usr/lib").apply { mkdirs() }
                    NdkRuntimeLibrariesInstaller.REQUIRED_LIBRARIES.forEach { File(lib, it).writeBytes(byteArrayOf(1, 2, 3)) }
                }
            }

            NdkRuntimeLibrariesInstaller(packageInstaller).install(root)

            assertEquals(1, calls)
            NdkRuntimeLibrariesInstaller(packageInstaller).install(root)
            assertEquals(1, calls)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `fails clearly when package did not provide required archives`() {
        val root = Files.createTempDirectory("qtcm-ndk-runtime-missing").toFile()
        try {
            val packageInstaller = object : ToolchainInstaller {
                override fun install(installRootDir: File) = Unit
            }
            val error = assertFailsWith<BuildEngineException> {
                NdkRuntimeLibrariesInstaller(packageInstaller).install(root)
            }
            assertTrue(error.message!!.contains("libunwind.a"))
            assertTrue(error.message!!.contains("libatomic.a"))
        } finally {
            root.deleteRecursively()
        }
    }
}
