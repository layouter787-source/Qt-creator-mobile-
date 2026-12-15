package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class FakeInstaller(private val shouldSucceed: Boolean = true) : ToolchainInstaller {
    var installCallCount = 0
    var lastInstallRootDir: File? = null
    override fun install(installRootDir: File) {
        installCallCount++
        lastInstallRootDir = installRootDir
        if (shouldSucceed) {
            File(installRootDir, "usr/bin").mkdirs()
            File(installRootDir, "usr/bin/clang").apply { createNewFile(); setExecutable(true) }
        }
    }
}

class ToolchainProvisionerTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() { tempDir = Files.createTempDirectory("amatch-toolchain-test").toFile() }

    @AfterTest
    fun tearDown() { tempDir.deleteRecursively() }

    @Test
    fun `installs into the explicit install root`() {
        val installRoot = File(tempDir, "cpp")
        val binaryPath = File(installRoot, "usr/bin/clang").absolutePath
        val installer = FakeInstaller()
        CachingToolchainProvisioner(binaryPath, installRoot, installer).ensureAvailable()
        assertEquals(1, installer.installCallCount)
        assertEquals(installRoot.absolutePath, installer.lastInstallRootDir?.absolutePath)
        assertTrue(File(binaryPath).exists())
    }

    @Test
    fun `does not reinstall when the toolchain is already present`() {
        val installRoot = File(tempDir, "cpp")
        val binaryPath = File(installRoot, "usr/bin/clang").absolutePath
        File(installRoot, "usr/bin").mkdirs()
        File(binaryPath).createNewFile()
        val installer = FakeInstaller()
        CachingToolchainProvisioner(binaryPath, installRoot, installer).ensureAvailable()
        assertEquals(0, installer.installCallCount)
    }

    @Test
    fun `reinstalls when one required compiler runtime artifact is missing`() {
        val installRoot = File(tempDir, "kotlin")
        File(installRoot, "lib").mkdirs()
        File(installRoot, "lib/kotlin-compiler.jar").writeText("compiler")
        val installer = object : ToolchainInstaller {
            var calls = 0
            override fun install(root: File) {
                calls++
                File(root, "lib").mkdirs()
                File(root, "lib/kotlin-compiler.jar").writeText("compiler")
                File(root, "lib/kotlin-preloader.jar").writeText("preloader")
            }
        }
        val manifest = ManifestSpec(
            "kotlin-cli", "test", "test",
            listOf("lib/kotlin-compiler.jar", "lib/kotlin-preloader.jar"),
        )
        CachingToolchainProvisioner(
            File(installRoot, "lib/kotlin-compiler.jar").absolutePath,
            installRoot,
            installer,
            manifest = manifest,
        ).ensureAvailable()
        assertEquals(1, installer.calls)
        assertTrue(File(installRoot, "lib/kotlin-preloader.jar").isFile)
        assertTrue(InstallManifestStore.verify(installRoot, "kotlin-cli") is ManifestVerification.Ok)
    }

    @Test
    fun `fails loudly when installation does not produce the expected binary`() {
        val installRoot = File(tempDir, "cpp")
        val binaryPath = File(installRoot, "usr/bin/clang").absolutePath
        assertFailsWith<BuildEngineException> {
            CachingToolchainProvisioner(binaryPath, installRoot, FakeInstaller(shouldSucceed = false)).ensureAvailable()
        }
    }
}
