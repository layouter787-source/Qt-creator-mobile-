package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JavaCompileCommandBuilderTest {

    @Test
    fun `builds a javac command with output directory and source`() {
        val config = JavaToolchainConfig(javacPath = "/toolchain/java/bin/javac")
        val task = CompileTask(
            id = "compile:app:Main.java",
            language = Language.JAVA,
            sourcePath = "src/Main.java",
            outputPath = "build/app/classes/Main.class",
        )

        val command = JavaCompileCommandBuilder.build(task, config)

        assertEquals("/toolchain/java/bin/javac", command[0])
        assertEquals("build/app/classes", command[command.indexOf("-d") + 1])
        assertEquals("src/Main.java", command.last())
    }

    @Test
    fun `adds Kotlin runtime jars when Java interoperates with Kotlin sources`() {
        val config = JavaToolchainConfig(
            javacPath = "/toolchain/java/bin/javac",
            androidJarPath = "/android/android.jar",
            classOutputDir = "/build/classes",
            classpathJars = listOf("/toolchain/kotlin/compose-libs/kotlin-stdlib.jar"),
        )
        val task = CompileTask("compile:app:Bridge.java", Language.JAVA, "src/Bridge.java", "/build/classes/Bridge.class")

        val command = JavaCompileCommandBuilder.build(task, config)
        val classpath = command[command.indexOf("-classpath") + 1].split(java.io.File.pathSeparator)

        assertTrue("/android/android.jar" in classpath)
        assertTrue("/toolchain/kotlin/compose-libs/kotlin-stdlib.jar" in classpath)
        assertTrue("/build/classes" in classpath)
    }

    @Test
    fun `rejects non-java tasks`() {
        val config = JavaToolchainConfig(javacPath = "/toolchain/java/bin/javac")
        val cppTask = CompileTask(
            id = "compile:app:main.cpp",
            language = Language.CPP,
            sourcePath = "main.cpp",
            outputPath = "main.o",
        )

        assertFailsWith<IllegalArgumentException> { JavaCompileCommandBuilder.build(cppTask, config) }
    }
}

class KotlinCompileCommandBuilderTest {

    private val testCompilerHome = kotlin.io.path.createTempDirectory("qtcm-kotlin-builder").toFile().apply {
        val lib = java.io.File(this, "lib").apply { mkdirs() }
        listOf("kotlin-compiler.jar", "kotlin-stdlib.jar").forEach {
            java.io.File(lib, it).writeBytes(byteArrayOf(1))
        }
    }
    private val plainConfig = KotlinToolchainConfig(
        kotlincPath = java.io.File(testCompilerHome, "bin/kotlinc").absolutePath,
        javaHome = "/toolchain/java",
    )

    @Test
    fun `builds a kotlinc command with output directory and source`() {
        val task = CompileTask(
            id = "compile:app:Main.kt",
            language = Language.KOTLIN,
            sourcePath = "src/Main.kt",
            outputPath = "build/app/classes/Main.class",
        )

        val command = KotlinCompileCommandBuilder.build(task, plainConfig)

        assertEquals("/toolchain/java/bin/java", command[0])
        assertTrue(command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
        assertEquals("build/app/classes", command[command.indexOf("-d") + 1])
        assertEquals("src/Main.kt", command.last())
    }

    @Test
    fun `includes classpath and compose plugin when configured`() {
        val config = plainConfig.copy(
            classpathJars = listOf("/toolchain/kotlin/compose-libs/runtime-1.13.1.jar", "/toolchain/kotlin/compose-libs/material3-1.5.0.jar"),
            composeCompilerPluginJar = "/toolchain/kotlin/compose-libs/kotlin-compose-compiler-plugin-embeddable-2.5.0.jar",
        )
        val task = CompileTask("compile:app:Screen.kt", Language.KOTLIN, "src/Screen.kt", "build/Screen.class")

        val command = KotlinCompileCommandBuilder.build(task, config)

        val classpathArg = command[command.indexOf("-classpath") + 1]
        assertTrue(classpathArg.contains("runtime-1.13.1.jar"))
        assertTrue(classpathArg.contains("material3-1.5.0.jar"))
        assertTrue(command.any { it.startsWith("-Xplugin=") && it.contains("kotlin-compose-compiler-plugin") })
    }

    @Test
    fun `omits classpath and plugin flags when not configured`() {
        val task = CompileTask("compile:app:Plain.kt", Language.KOTLIN, "src/Plain.kt", "build/Plain.class")

        val command = KotlinCompileCommandBuilder.build(task, plainConfig)

        assertTrue(command.none { it == "-classpath" })
        assertTrue(command.none { it.startsWith("-Xplugin=") })
    }

    @Test
    fun `excludes Jansi and JLine terminal native providers on Android`() {
        val home = kotlin.io.path.createTempDirectory("qtcm-kotlin-home").toFile()
        try {
            val lib = java.io.File(home, "lib").apply { mkdirs() }
            listOf(
                "kotlin-compiler.jar",
                "kotlin-stdlib.jar",
                "jansi-2.4.0.jar",
                "jline-terminal-jansi-3.27.1.jar",
                "jline-terminal-jna-3.27.1.jar",
                "jline-terminal-jni-3.27.1.jar",
                "jline-native-3.27.1.jar",
                "jline-terminal-3.27.1.jar",
            ).forEach { java.io.File(lib, it).writeBytes(byteArrayOf(1)) }

            val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "src/Main.kt", "build/Main.class")
            val command = KotlinCompileCommandBuilder.build(
                task,
                plainConfig.copy(kotlincPath = java.io.File(home, "bin/kotlinc").absolutePath),
            )
            val cp = command[command.indexOf("-cp") + 1]
            assertTrue(cp.contains("kotlin-compiler.jar"))
            assertTrue(cp.contains("kotlin-stdlib.jar"))
            assertTrue(cp.contains("jline-terminal-3.27.1.jar"))
            assertTrue(!cp.contains("jansi"))
            assertTrue(!cp.contains("jline-terminal-jna"))
            assertTrue(!cp.contains("jline-terminal-jni"))
            assertTrue(!cp.contains("jline-terminal-jansi"))
            assertTrue(!cp.contains("*"))
            assertTrue(command.contains("-Djansi.mode=strip"))
            assertTrue(command.contains("-Dorg.jline.terminal.dumb=true"))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun `fails closed when Kotlin compiler libraries are missing`() {
        val home = kotlin.io.path.createTempDirectory("qtcm-kotlin-missing").toFile()
        try {
            val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "src/Main.kt", "build/Main.class")
            val error = assertFailsWith<BuildEngineException> {
                KotlinCompileCommandBuilder.build(
                    task,
                    plainConfig.copy(kotlincPath = java.io.File(home, "bin/kotlinc").absolutePath),
                )
            }
            assertTrue(error.message.orEmpty().contains("Kotlin compiler libraries not found"))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun `rejects non-kotlin tasks`() {
        val javaTask = CompileTask(
            id = "compile:app:Main.java",
            language = Language.JAVA,
            sourcePath = "Main.java",
            outputPath = "Main.class",
        )

        assertFailsWith<IllegalArgumentException> { KotlinCompileCommandBuilder.build(javaTask, plainConfig) }
    }
}
