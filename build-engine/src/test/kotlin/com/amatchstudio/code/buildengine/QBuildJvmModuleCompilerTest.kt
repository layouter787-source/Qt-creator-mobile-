package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependency
import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspace
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QBuildJvmModuleCompilerTest {
    private class RecordingRunner : ProcessRunner {
        val commands = mutableListOf<List<String>>()
        var failAt: Int? = null

        override fun run(command: List<String>, workingDir: File): ProcessResult {
            commands += command
            val failed = failAt == commands.size
            return ProcessResult(if (failed) 1 else 0, if (failed) "" else "ok", if (failed) "compiler error" else "")
        }
    }

    @Test
    fun `scans conventional source folders and returns Android inputs`() {
        val root = Files.createTempDirectory("qbuild-scan").toFile()
        val module = File(root, "app")
        File(module, "src/main/java/demo").apply { mkdirs() }.resolve("Main.java").writeText("class Main {}")
        File(module, "src/main/kotlin/demo").apply { mkdirs() }.resolve("Screen.kt").writeText("class Screen")
        File(module, "src/main/cpp").apply { mkdirs() }.resolve("native.cpp").writeText("int answer() { return 42; }")
        File(module, "src/main/res/values").apply { mkdirs() }.resolve("strings.xml").writeText("<resources/>")
        File(module, "src/main").resolve("AndroidManifest.xml").writeText("<manifest/>")
        File(module, "build/generated").apply { mkdirs() }.resolve("Ignored.java").writeText("class Ignored {}")

        val sources = QBuildModuleSourceScanner.scan(
            root,
            BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        )

        assertEquals(listOf("Main.java"), sources.java.map { it.name })
        assertEquals(listOf("Screen.kt"), sources.kotlin.map { it.name })
        assertEquals(listOf("native.cpp"), sources.cpp.map { it.name })
        assertTrue(sources.manifest?.isFile == true)
        assertTrue(sources.resourcesDirectory?.isDirectory == true)
    }

    @Test
    fun `scans legacy amatch roots for a workspace-root application module`() {
        val root = Files.createTempDirectory("qbuild-legacy-roots").toFile()
        File(root, "src/java/demo").apply { mkdirs() }.resolve("MainActivity.java")
            .writeText("package demo; public class MainActivity {}")
        File(root, "src/kotlin/demo").apply { mkdirs() }.resolve("Screen.kt")
            .writeText("package demo; class Screen")
        File(root, "src/native").apply { mkdirs() }.resolve("native-lib.cpp")
            .writeText("int native_value() { return 1; }")
        File(root, "res/values").apply { mkdirs() }.resolve("strings.xml")
            .writeText("<resources/>")

        val sources = QBuildModuleSourceScanner.scan(
            root,
            BuildModule("app", ".", BuildModuleType.ANDROID_APP, "demo.app", 26),
        )

        assertEquals(listOf("MainActivity.java"), sources.java.map { it.name })
        assertEquals(listOf("Screen.kt"), sources.kotlin.map { it.name })
        assertEquals(listOf("native-lib.cpp"), sources.cpp.map { it.name })
        assertTrue(sources.resourcesDirectory?.isDirectory == true)
    }

    @Test
    fun `compiles dependent modules in order and Kotlin before Java per module`() {
        val root = Files.createTempDirectory("qbuild-jvm-compile").toFile()
        File(root, "core/src/main/java/demo").apply { mkdirs() }
            .resolve("Core.java").writeText("package demo; public class Core {}")
        File(root, "app/src/main/kotlin/demo").apply { mkdirs() }
            .resolve("Screen.kt").writeText("package demo; class Screen")
        File(root, "app/src/main/java/demo").apply { mkdirs() }
            .resolve("Main.java").writeText("package demo; public class Main {}")

        val workspace = BuildWorkspace(
            1,
            "compile-workspace",
            listOf(
                BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26,
                    listOf(BuildDependency(BuildDependencyKind.PROJECT, "core"))),
                BuildModule("core", "core", BuildModuleType.JAVA_LIBRARY),
            ),
        )
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val runner = RecordingRunner()
        val kotlinLib = File(root, "toolchain/kotlin/lib").apply { mkdirs() }
        File(kotlinLib, "kotlin-compiler.jar").writeText("compiler")
        File(kotlinLib, "kotlin-preloader.jar").writeText("preloader")
        val result = QBuildJvmModuleCompiler(runner).compile(
            root,
            plan,
            emptyList(),
            QBuildJvmToolchain(
                javaPath = "/toolchain/java",
                androidJarPath = "/sdk/android.jar",
                kotlinHome = File(root, "toolchain/kotlin").absolutePath,
            ),
            File(root, ".qbuild"),
        )

        assertTrue(result.succeeded)
        assertEquals(listOf("qbuild-java:core", "qbuild-kotlin:app", "qbuild-java:app"), result.steps.map { it.stepName })
        assertEquals(3, runner.commands.size)
        val appKotlinCommand = runner.commands[1]
        val appJavaCommand = runner.commands[2]
        assertTrue(appKotlinCommand.contains("-classpath"))
        assertTrue(appKotlinCommand.joinToString(" ").contains("core/classes"))
        assertTrue(appJavaCommand.joinToString(" ").contains("core/classes"))
        assertTrue(appKotlinCommand.any { it.endsWith("Main.java") })
        assertTrue(result.moduleOutputs.containsKey("app"))
    }

    @Test
    fun `stops immediately when a module compiler fails`() {
        val root = Files.createTempDirectory("qbuild-jvm-failure").toFile()
        File(root, "app/src/main/java").apply { mkdirs() }.resolve("Main.java").writeText("class Main {}")
        val workspace = BuildWorkspace(
            1, "failure",
            listOf(BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26))
        )
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val runner = RecordingRunner().apply { failAt = 1 }

        val result = QBuildJvmModuleCompiler(runner).compile(
            root, plan, emptyList(),
            QBuildJvmToolchain("/toolchain/java", "/sdk/android.jar"),
            File(root, ".qbuild"),
        )

        assertFalse(result.succeeded)
        assertEquals(1, result.steps.size)
        assertFalse(result.moduleOutputs.containsKey("app"))
    }
}
