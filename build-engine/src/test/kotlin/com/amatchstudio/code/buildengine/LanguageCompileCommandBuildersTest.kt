package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JavaCompileCommandBuilderTest {
    @Test
    fun `builds javac through the Android Java runtime and includes Android classpath`() {
        val config = JavaToolchainConfig(
            javaPath = "/toolchain/java/bin/java",
            androidJarPath = "/toolchain/packaging/android.jar",
            classOutputDir = "build/app/compiler-output/classes",
        )
        val task = CompileTask(
            id = "compile:app:Main.java",
            language = Language.JAVA,
            sourcePath = "src/Main.java",
            outputPath = "build/app/classes/Main.class",
        )

        val command = JavaCompileCommandBuilder.build(task, config)

        assertEquals("/toolchain/java/bin/java", command[0])
        assertTrue(command.contains("-m"))
        assertTrue(command.contains("jdk.compiler/com.sun.tools.javac.Main"))
        assertTrue(command.contains("--release"))
        assertEquals("17", command[command.indexOf("--release") + 1])
        assertTrue(command.contains("-classpath"))
        assertTrue(command[command.indexOf("-classpath") + 1].contains("android.jar"))
        assertEquals("build/app/compiler-output/classes", command[command.indexOf("-d") + 1])
        assertEquals("src/Main.java", command.last())
    }

    @Test
    fun `provides a real Java compiler startup probe`() {
        assertEquals(
            listOf("/toolchain/java/bin/java", "-m", "jdk.compiler/com.sun.tools.javac.Main", "-version"),
            JavaCompileCommandBuilder.versionCommand("/toolchain/java/bin/java"),
        )
    }

    @Test
    fun `rejects non-java tasks`() {
        val config = JavaToolchainConfig(javaPath = "/toolchain/java/bin/java")
        val cppTask = CompileTask("compile:app:main.cpp", Language.CPP, "main.cpp", "main.o")
        assertFailsWith<IllegalArgumentException> { JavaCompileCommandBuilder.build(cppTask, config) }
    }
}

class KotlinCompileCommandBuilderTest {
    private val plainConfig = KotlinToolchainConfig(
        javaPath = "/toolchain/java/bin/java",
        kotlinHome = "/toolchain/kotlin",
    )

    @Test
    fun `builds a Kotlin command through the JVM preloader without the shell launcher`() {
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "src/Main.kt", "build/app/classes/Main.class")
        val command = KotlinCompileCommandBuilder.build(task, plainConfig)

        assertEquals("/toolchain/java/bin/java", command[0])
        assertTrue(command.contains("org.jetbrains.kotlin.preloading.Preloader"))
        assertTrue(command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
        assertTrue(command.contains("/toolchain/kotlin/lib/kotlin-preloader.jar"))
        assertTrue(command.contains("--enable-native-access=ALL-UNNAMED"))
        assertTrue(command.contains("--sun-misc-unsafe-memory-access=allow"))
        assertTrue(command.contains("-jvm-target"))
        assertEquals("17", command[command.indexOf("-jvm-target") + 1])
        assertTrue(command.contains("-Djansi.mode=strip"))
        assertTrue(command.contains("-Djansi.graceful=true"))
        assertTrue(command.contains("/toolchain/kotlin/lib/kotlin-compiler.jar"))
        assertEquals("build/app/classes", command[command.indexOf("-d") + 1])
        assertTrue(command.contains("src/Main.kt"))
    }

    @Test
    fun `uses the explicitly configured Kotlin class output directory`() {
        val config = plainConfig.copy(classOutputDir = "build/intermediates/app/classes")
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "src/Main.kt", "build/app/classes/Main.class")
        val command = KotlinCompileCommandBuilder.build(task, config)

        assertEquals("build/intermediates/app/classes", command[command.indexOf("-d") + 1])
    }

    @Test
    fun `includes Android and Compose classpath and compiler plugin when configured`() {
        val config = plainConfig.copy(
            classpathJars = listOf("/toolchain/packaging/android.jar", "/toolchain/kotlin/compose-libs/runtime.jar"),
            composeCompilerPluginJar = "/toolchain/kotlin/compose-libs/kotlin-compose-compiler-plugin-embeddable.jar",
        )
        val task = CompileTask("compile:app:Screen.kt", Language.KOTLIN, "src/Screen.kt", "build/Screen.class")
        val command = KotlinCompileCommandBuilder.build(task, config)
        val classpath = command[command.indexOf("-classpath") + 1]

        assertTrue(classpath.contains("android.jar"))
        assertTrue(classpath.contains("runtime.jar"))
        assertTrue(command.any { it.startsWith("-Xplugin=") && it.contains("kotlin-compose-compiler-plugin") })
    }

    @Test
    fun `provides a real Kotlin compiler startup probe`() {
        val command = KotlinCompileCommandBuilder.versionCommand(plainConfig)
        assertEquals("/toolchain/java/bin/java", command.first())
        assertTrue(command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"))
        assertEquals("-version", command.last())
    }

    @Test
    fun `includes project Java sources for Kotlin symbol resolution`() {
        val task = CompileTask("compile:app:Main.kt", Language.KOTLIN, "Main.kt", "build/Main.class")
        val command = KotlinCompileCommandBuilder.build(
            task,
            plainConfig.copy(javaSourceStubs = listOf("src/Greeter.java")),
        )
        assertTrue(command.contains("src/Greeter.java"))
    }

    @Test
    fun `rejects non-kotlin tasks`() {
        val javaTask = CompileTask("compile:app:Main.java", Language.JAVA, "Main.java", "Main.class")
        assertFailsWith<IllegalArgumentException> { KotlinCompileCommandBuilder.build(javaTask, plainConfig) }
    }
}
