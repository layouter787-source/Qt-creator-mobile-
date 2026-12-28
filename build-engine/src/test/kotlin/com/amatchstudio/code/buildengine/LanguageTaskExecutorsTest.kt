package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeEnvironmentProcessRunner(private val result: ProcessResult) : EnvironmentProcessRunner {
    var lastCommand: List<String>? = null
    var lastEnv: Map<String, String>? = null
    override fun run(command: List<String>, workingDir: File): ProcessResult = run(command, workingDir, emptyMap())
    override fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult {
        lastCommand = command
        lastEnv = env
        return result
    }
}

/** Nunca File("."): os executores limpam a pasta de saida e apagavam o build do proprio modulo. */
private fun temporaryWorkspace(): File =
    java.nio.file.Files.createTempDirectory("language-executor").toFile().apply { deleteOnExit() }

class ClassOutputCleanerTest {
    @Test
    fun `a compile output that resolves to the workspace never deletes the project`() {
        val workspace = temporaryWorkspace()
        val source = File(workspace, "B.java").apply { writeText("class B {}") }
        val stale = File(workspace, "Old.class").apply { writeText("x") }
        val executor = JavaTaskExecutor(
            JavaToolchainConfig("/t/java/bin/java"), FakeProcessRunner(ProcessResult(0, "ok", "")), workspace,
        )
        assertTrue(executor.execute(CompileTask("compile:app:B.java", Language.JAVA, "B.java", "B.class")).succeeded)
        assertTrue(source.isFile)
        assertTrue(!stale.exists())
    }

    @Test
    fun `an explicit output that contains the sources is refused`() {
        val workspace = temporaryWorkspace()
        val source = File(workspace, "src/B.java").apply { parentFile.mkdirs(); writeText("class B {}") }
        kotlin.test.assertFailsWith<BuildEngineException> {
            ClassOutputCleaner.prepare(File(workspace, "src"), workspace, listOf(source), dedicated = true)
        }
        assertTrue(source.isFile)
    }
}

class JavaTaskExecutorTest {
    @Test
    fun `compiles Java through the JDK compiler module`() {
        val runner = FakeProcessRunner(ProcessResult(0, "ok", ""))
        val executor = JavaTaskExecutor(JavaToolchainConfig("/toolchain/java/bin/java"), runner, temporaryWorkspace())
        val task = CompileTask("compile:app:Main.java", Language.JAVA, "Main.java", "build/Main.class")
        val result = executor.execute(task)

        assertTrue(result.succeeded)
        assertEquals("/toolchain/java/bin/java", runner.lastCommand!!.first())
        assertTrue(runner.lastCommand!!.contains("jdk.compiler/com.sun.tools.javac.Main"))
        assertTrue(runner.lastCommand!!.any { it.endsWith("/Main.java") })
    }

    @Test
    fun `refuses non-java tasks`() {
        val runner = FakeProcessRunner(ProcessResult(0, "", ""))
        val executor = JavaTaskExecutor(JavaToolchainConfig("/toolchain/java/bin/java"), runner, temporaryWorkspace())
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")
        kotlin.test.assertFailsWith<BuildEngineException> { executor.execute(task) }
    }
}

class KotlinTaskExecutorTest {
    private fun config() = KotlinToolchainConfig(
        javaPath = "/toolchain/java/bin/java",
        kotlinHome = "/toolchain/kotlin",
    )

    @Test
    fun `compiles Kotlin using the JVM preloader`() {
        val runner = FakeProcessRunner(ProcessResult(0, "ok", ""))
        val executor = KotlinTaskExecutor(config(), runner, temporaryWorkspace())
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")
        val result = executor.execute(task)

        assertTrue(result.succeeded)
        assertEquals("/toolchain/java/bin/java", runner.lastCommand!!.first())
        assertTrue(runner.lastCommand!!.contains("org.jetbrains.kotlin.preloading.Preloader"))
        assertTrue(runner.lastCommand!!.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
        assertTrue(runner.lastCommand!!.any { it.endsWith("/Main.kt") })
    }

    @Test
    fun `refuses non-kotlin tasks`() {
        val runner = FakeProcessRunner(ProcessResult(0, "", ""))
        val executor = KotlinTaskExecutor(config(), runner, temporaryWorkspace())
        val task = CompileTask("compile:app:Main.java", Language.JAVA, "Main.java", "build/Main.class")
        kotlin.test.assertFailsWith<BuildEngineException> { executor.execute(task) }
    }
}

class CompositeTaskExecutorTest {
    @Test
    fun `dispatches each task to the matching language executor`() {
        val cppRunner = FakeProcessRunner(ProcessResult(0, "cpp-ok", ""))
        val javaRunner = FakeProcessRunner(ProcessResult(0, "java-ok", ""))
        val kotlinRunner = FakeProcessRunner(ProcessResult(0, "kotlin-ok", ""))
        val composite = CompositeTaskExecutor(
            cppExecutor = CppTaskExecutor(NdkConfig("/t/clang", "/t/sysroot"), cppRunner, temporaryWorkspace()),
            javaExecutor = JavaTaskExecutor(JavaToolchainConfig("/t/java/bin/java"), javaRunner, temporaryWorkspace()),
            kotlinExecutor = KotlinTaskExecutor(
                KotlinToolchainConfig(javaPath = "/t/java/bin/java", kotlinHome = "/t/kotlin"),
                kotlinRunner,
                temporaryWorkspace(),
            ),
        )
        val cppTask = CompileTask("compile:app:a.cpp", Language.CPP, "a.cpp", "a.o")
        val javaTask = CompileTask("compile:app:B.java", Language.JAVA, "B.java", "B.class")
        val kotlinTask = CompileTask("compile:app:C.kt", Language.KOTLIN, "C.kt", "C.class")

        assertEquals("cpp-ok", composite.execute(cppTask).log)
        assertEquals("java-ok", composite.execute(javaTask).log)
        assertEquals("kotlin-ok", composite.execute(kotlinTask).log)
    }
}
