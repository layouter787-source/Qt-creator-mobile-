package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JavaTaskExecutorTest {
    @Test
    fun `compiles a java task successfully`() {
        val runner = FakeProcessRunner(ProcessResult(0, "ok", ""))
        val executor = JavaTaskExecutor(JavaToolchainConfig("/toolchain/java/bin/javac"), runner, File("."))
        val task = CompileTask("compile:app:Main.java", Language.JAVA, "Main.java", "build/Main.class")

        val result = executor.execute(task)

        assertTrue(result.succeeded)
        assertTrue(runner.lastCommand!!.contains("Main.java"))
    }

    @Test
    fun `refuses non-java tasks`() {
        val runner = FakeProcessRunner(ProcessResult(0, "", ""))
        val executor = JavaTaskExecutor(JavaToolchainConfig("/toolchain/java/bin/javac"), runner, File("."))
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")

        kotlin.test.assertFailsWith<BuildEngineException> { executor.execute(task) }
    }
}

class KotlinTaskExecutorTest {

    private val compilerHome = Files.createTempDirectory("qtcm-kotlin-executor").toFile().apply {
        val lib = File(this, "lib").apply { mkdirs() }
        File(lib, "kotlin-compiler.jar").writeBytes(byteArrayOf(1))
        File(lib, "kotlin-stdlib.jar").writeBytes(byteArrayOf(1))
    }

    @AfterTest
    fun tearDown() {
        compilerHome.deleteRecursively()
    }

    private fun config() = KotlinToolchainConfig(
        kotlincPath = File(compilerHome, "bin/kotlinc").absolutePath,
        javaHome = "/toolchain/java",
    )

    @Test
    fun `compiles a kotlin task successfully`() {
        val runner = FakeProcessRunner(ProcessResult(0, "ok", ""))
        val executor = KotlinTaskExecutor(config(), runner, File("."))
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")

        val result = executor.execute(task)

        assertTrue(result.succeeded)
        assertTrue(runner.lastCommand!!.contains("Main.kt"))
    }

    @Test
    fun `starts Kotlin compiler through the Java JVM entry point`() {
        val runner = FakeProcessRunner(ProcessResult(0, "ok", ""))
        val executor = KotlinTaskExecutor(config(), runner, File("."))
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")

        executor.execute(task)

        assertEquals("/toolchain/java/bin/java", runner.lastCommand?.first())
        assertTrue(runner.lastCommand!!.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
    }

    @Test
    fun `excludes Jansi native bridge from Kotlin compiler classpath`() {
        val home = Files.createTempDirectory("qtcm-kotlin-home").toFile()
        try {
            val lib = File(home, "lib").apply { mkdirs() }
            File(lib, "kotlin-compiler.jar").writeBytes(byteArrayOf(1))
            File(lib, "kotlin-stdlib.jar").writeBytes(byteArrayOf(1))
            File(lib, "jansi-2.4.0.jar").writeBytes(byteArrayOf(1))
            val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")
            val localConfig = KotlinToolchainConfig(
                kotlincPath = File(home, "bin/kotlinc").absolutePath,
                javaHome = "/toolchain/java",
            )

            val command = KotlinCompileCommandBuilder.build(task, localConfig)
            val classpath = command[command.indexOf("-cp") + 1]

            assertTrue(classpath.contains("kotlin-compiler.jar"))
            assertTrue(classpath.contains("kotlin-stdlib.jar"))
            kotlin.test.assertFalse(classpath.contains("jansi-2.4.0.jar"))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun `refuses non-kotlin tasks`() {
        val runner = FakeProcessRunner(ProcessResult(0, "", ""))
        val executor = KotlinTaskExecutor(config(), runner, File("."))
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

        val kotlinHome = Files.createTempDirectory("qtcm-composite-kotlin").toFile()
        try {
            val compilerLib = File(kotlinHome, "lib").apply { mkdirs() }
            File(compilerLib, "kotlin-compiler.jar").writeBytes(byteArrayOf(1))
            File(compilerLib, "kotlin-stdlib.jar").writeBytes(byteArrayOf(1))
            val composite = CompositeTaskExecutor(
                cppExecutor = CppTaskExecutor(NdkConfig("/t/clang", "/t/sysroot"), cppRunner, File(".")),
                javaExecutor = JavaTaskExecutor(JavaToolchainConfig("/t/javac"), javaRunner, File(".")),
                kotlinExecutor = KotlinTaskExecutor(
                    KotlinToolchainConfig(
                        kotlincPath = File(kotlinHome, "bin/kotlinc").absolutePath,
                        javaHome = "/t/java",
                    ),
                    kotlinRunner,
                    File("."),
                ),
            )

            val cppTask = CompileTask("compile:app:a.cpp", Language.CPP, "a.cpp", "a.o")
            val javaTask = CompileTask("compile:app:B.java", Language.JAVA, "B.java", "B.class")
            val kotlinTask = CompileTask("compile:app:C.kt", Language.KOTLIN, "C.kt", "C.class")

            assertEquals("cpp-ok", composite.execute(cppTask).log)
            assertEquals("java-ok", composite.execute(javaTask).log)
            assertEquals("kotlin-ok", composite.execute(kotlinTask).log)
        } finally {
            kotlinHome.deleteRecursively()
        }

    }
}
