package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuildPipelineFactoryTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() { tempDir = Files.createTempDirectory("amatch-factory-test").toFile() }

    @AfterTest
    fun tearDown() { tempDir.deleteRecursively() }

    @Test
    fun `a Kotlin task fails with a clear message when compiler runtime jars are missing`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        val executor = BuildPipelineFactory.createTaskExecutor(paths, FakeProcessRunner(ProcessResult(0, "", "")), tempDir)
        val result = executor.execute(CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class"))

        assertFalse(result.succeeded)
        assertTrue(result.log.contains("Kotlin"))
    }

    @Test
    fun `installed Kotlin starts through Android Java with the preloader`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        paths.java.parentFile.mkdirs()
        paths.java.writeText("fake java")
        paths.kotlinCompilerJar.parentFile.mkdirs()
        paths.kotlinCompilerJar.writeText("fake compiler")
        paths.kotlinPreloaderJar.writeText("fake preloader")
        paths.composeLibsDir.mkdirs()
        File(paths.composeLibsDir, "kotlin-stdlib-2.5.0.jar").writeText("x")
        File(paths.composeLibsDir, "material3-1.4.0.jar").writeText("x")
        File(paths.composeLibsDir, "kotlin-compose-compiler-plugin-embeddable-2.5.0.jar").writeText("x")

        val runner = object : ProcessRunner {
            var command: List<String>? = null
            override fun run(command: List<String>, workingDir: File): ProcessResult {
                this.command = command
                return ProcessResult(0, "ok", "")
            }
        }
        val executor = BuildPipelineFactory.createTaskExecutor(paths, runner, tempDir)
        val result = executor.execute(CompileTask("compile:app:Screen.kt", Language.KOTLIN, "Screen.kt", "build/Screen.class"))

        assertTrue(result.succeeded)
        val command = runner.command!!
        assertEquals(paths.java.absolutePath, command.first())
        assertTrue(command.contains("org.jetbrains.kotlin.preloading.Preloader"))
        assertTrue(command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
        assertTrue(command[command.indexOf("-classpath") + 1].contains("material3-1.4.0.jar"))
        assertTrue(command.any { it.startsWith("-Xplugin=") && it.contains("kotlin-compose-compiler-plugin") })
    }

    @Test
    fun `installed Java uses the JDK compiler module through the runtime`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        paths.java.parentFile.mkdirs()
        paths.java.writeText("fake java")
        val runner = object : ProcessRunner {
            var command: List<String>? = null
            override fun run(command: List<String>, workingDir: File): ProcessResult {
                this.command = command
                return ProcessResult(0, "ok", "")
            }
        }
        val executor = BuildPipelineFactory.createTaskExecutor(paths, runner, tempDir)
        val result = executor.execute(CompileTask("compile:app:Main.java", Language.JAVA, "Main.java", "build/Main.class"))

        assertTrue(result.succeeded)
        assertEquals(paths.java.absolutePath, runner.command!!.first())
        assertTrue(runner.command!!.contains("jdk.compiler/com.sun.tools.javac.Main"))
    }

    @Test
    fun `create generates the debug keystore in process once and reuses it afterwards`() {
        val paths = ToolchainPaths(File(tempDir, "toolchain"))
        val runner = FakeProcessRunner(ProcessResult(0, "", ""))
        BuildPipelineFactory.create(paths, runner, tempDir)
        assertTrue(paths.debugKeystore.isFile && paths.debugKeystore.length() > 0L)
        val firstBytes = paths.debugKeystore.readBytes()
        BuildPipelineFactory.create(paths, runner, tempDir)
        assertTrue(firstBytes.contentEquals(paths.debugKeystore.readBytes()), "o keystore valido nao deve ser regenerado")
    }
}
