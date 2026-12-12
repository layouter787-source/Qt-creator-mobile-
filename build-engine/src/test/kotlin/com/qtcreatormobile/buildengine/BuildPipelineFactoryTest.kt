package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuildPipelineFactoryTest {

    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("qtcm-factory-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `a kotlin task fails with a clear message when kotlin is not installed`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        val executor = BuildPipelineFactory.createTaskExecutor(paths, FakeProcessRunner(ProcessResult(0, "", "")), tempDir)

        val result = executor.execute(CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class"))

        assertFalse(result.succeeded)
        assertTrue(result.log.contains("Kotlin"))
    }

    @Test
    fun `an installed Kotlin launches the JVM with the Compose classpath and plugin`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        paths.kotlinc.parentFile.mkdirs()
        paths.kotlinc.writeText("fake kotlinc")
        File(paths.kotlinDir, "lib").mkdirs()
        File(paths.kotlinDir, "lib/kotlin-compiler.jar").writeBytes(byteArrayOf(1))
        File(paths.kotlinDir, "lib/kotlin-stdlib.jar").writeBytes(byteArrayOf(1))
        paths.composeLibsDir.mkdirs()
        File(paths.composeLibsDir, "material3-1.5.0.jar").writeText("x")
        File(paths.composeLibsDir, "kotlin-compose-compiler-plugin-embeddable-2.5.0.jar").writeText("x")

        val runner = object : EnvironmentProcessRunner {
            var command: List<String>? = null
            var env: Map<String, String>? = null
            override fun run(command: List<String>, workingDir: File): ProcessResult = run(command, workingDir, emptyMap())
            override fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult {
                this.command = command
                this.env = env
                return ProcessResult(0, "ok", "")
            }
        }
        val executor = BuildPipelineFactory.createTaskExecutor(paths, runner, tempDir)

        val result = executor.execute(CompileTask("compile:app:Screen.kt", Language.KOTLIN, "Screen.kt", "build/Screen.class"))

        assertTrue(result.succeeded)
        val command = runner.command!!
        assertEquals(paths.java.absolutePath, command.first())
        assertTrue(command.any { it == "-Dkotlin.home=" + paths.kotlinDir.absolutePath })
        assertTrue(command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
        assertTrue(command[command.indexOf("-classpath") + 1].contains("material3-${ComposeMaterial3Artifacts.MATERIAL3_VERSION}.jar"))
        assertTrue(command.any { it.startsWith("-Xplugin=") && it.contains("kotlin-compose-compiler-plugin") })
    }

    @Test
    fun `create generates a valid debug PKCS12 keystore and reuses it without invoking keytool`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        var processCalls = 0
        val runner = object : ProcessRunner {
            override fun run(command: List<String>, workingDir: File): ProcessResult {
                processCalls++
                return ProcessResult(127, "", "No child process should be needed to create the debug keystore.")
            }
        }

        BuildPipelineFactory.create(paths, runner, tempDir)

        assertTrue(paths.debugKeystore.isFile)
        assertTrue(paths.debugKeystore.length() > 0L)
        assertEquals(0, processCalls)

        val keyStore = KeyStore.getInstance("PKCS12")
        paths.debugKeystore.inputStream().use {
            keyStore.load(it, DebugKeystoreDefaults.STORE_PASSWORD.toCharArray())
        }
        assertTrue(keyStore.isKeyEntry(DebugKeystoreDefaults.KEY_ALIAS))

        val digest = MessageDigest.getInstance("SHA-256")
        val originalHash = digest.digest(paths.debugKeystore.readBytes())

        BuildPipelineFactory.create(paths, runner, tempDir)

        val reusedHash = digest.digest(paths.debugKeystore.readBytes())
        assertContentEquals(originalHash, reusedHash, "A valid debug keystore should be reused unchanged.")
        assertEquals(0, processCalls)
    }
}
