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
            if (!failed) {
                val outputIndex = command.indexOf("-d")
                if (outputIndex >= 0 && outputIndex + 1 < command.size) {
                    val output = File(command[outputIndex + 1]).apply { mkdirs() }
                    val isKotlin = command.contains("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
                    val sourceFiles = command.filter { path ->
                        val file = File(path)
                        file.isFile && (if (isKotlin) file.extension == "kt" else file.extension == "java")
                    }.map(::File)
                    sourceFiles.forEach { source ->
                        File(output, source.nameWithoutExtension + ".class").writeText(source.readText())
                    }
                }
            }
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

    @Test
    fun `reuses Kotlin module outputs between compiler instances and invalidates on one Kotlin source change`() {
        val root = Files.createTempDirectory("qbuild-kotlin-incremental").toFile()
        val source = File(root, "app/src/main/kotlin/Main.kt").apply {
            parentFile.mkdirs()
            writeText("class Main { val value = 1 }")
        }
        val kotlinHome = File(root, "toolchain/kotlin").apply { File(this, "lib").mkdirs() }
        File(kotlinHome, "lib/kotlin-compiler.jar").writeText("compiler")
        File(kotlinHome, "lib/kotlin-preloader.jar").writeText("preloader")
        val androidJar = File(root, "android.jar").apply { writeText("android") }
        val workspace = BuildWorkspace(1, "kotlin-cache", listOf(
            BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        ))
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val outputRoot = File(root, ".qbuild")
        val toolchain = QBuildJvmToolchain("/toolchain/java", androidJar.absolutePath, kotlinHome.absolutePath)

        val firstRunner = RecordingRunner()
        val first = QBuildJvmModuleCompiler(firstRunner).compile(root, plan, emptyList(), toolchain, outputRoot)
        assertTrue(first.succeeded)
        assertEquals(1, firstRunner.commands.size)
        assertEquals("RECOMPILED", first.steps.single().status)

        val unchangedRunner = RecordingRunner()
        val unchanged = QBuildJvmModuleCompiler(unchangedRunner).compile(root, plan, emptyList(), toolchain, outputRoot)
        assertTrue(unchanged.succeeded)
        assertEquals(0, unchangedRunner.commands.size)
        assertEquals("UP-TO-DATE", unchanged.steps.single().status)

        source.writeText("class Main { val value = 2 }")
        val changedRunner = RecordingRunner()
        val changed = QBuildJvmModuleCompiler(changedRunner).compile(root, plan, emptyList(), toolchain, outputRoot)
        assertTrue(changed.succeeded)
        assertEquals(1, changedRunner.commands.size)
        assertEquals("RECOMPILED", changed.steps.single().status)
    }

    @Test
    fun `reuses Java module outputs and recompiles after a Java source change`() {
        val root = Files.createTempDirectory("qbuild-java-incremental").toFile()
        val source = File(root, "app/src/main/java/Main.java").apply {
            parentFile.mkdirs()
            writeText("class Main { int value() { return 1; } }")
        }
        val androidJar = File(root, "android.jar").apply { writeText("android") }
        val workspace = BuildWorkspace(1, "java-cache", listOf(
            BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        ))
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val outputRoot = File(root, ".qbuild")
        val toolchain = QBuildJvmToolchain("/toolchain/java", androidJar.absolutePath)

        val firstRunner = RecordingRunner()
        assertTrue(QBuildJvmModuleCompiler(firstRunner).compile(root, plan, emptyList(), toolchain, outputRoot).succeeded)
        assertEquals(1, firstRunner.commands.size)

        val unchangedRunner = RecordingRunner()
        val unchanged = QBuildJvmModuleCompiler(unchangedRunner).compile(root, plan, emptyList(), toolchain, outputRoot)
        assertTrue(unchanged.succeeded)
        assertEquals(0, unchangedRunner.commands.size)
        assertEquals("UP-TO-DATE", unchanged.steps.single().status)

        source.writeText("class Main { int value() { return 2; } }")
        val changedRunner = RecordingRunner()
        val changed = QBuildJvmModuleCompiler(changedRunner).compile(root, plan, emptyList(), toolchain, outputRoot)
        assertTrue(changed.succeeded)
        assertEquals(1, changedRunner.commands.size)
        assertEquals("RECOMPILED", changed.steps.single().status)
    }

    @Test
    fun `Java change recompiles only its source and transitive in-module consumers`() {
        val root = Files.createTempDirectory("qbuild-java-file-incremental").toFile()
        val sourceRoot = File(root, "app/src/main/java/demo").apply { mkdirs() }
        val helper = sourceRoot.resolve("Helper.java").apply { writeText("package demo; class Helper { int value() { return 1; } }") }
        val main = sourceRoot.resolve("Main.java").apply { writeText("package demo; class Main { Helper helper; }") }
        val independent = sourceRoot.resolve("Independent.java").apply { writeText("package demo; class Independent {}") }
        val workspace = BuildWorkspace(1, "java-file-incremental", listOf(
            BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        ))
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val outputRoot = File(root, ".qbuild")
        val toolchain = QBuildJvmToolchain("/toolchain/java", "/sdk/android.jar")

        val firstRunner = RecordingRunner()
        assertTrue(QBuildJvmModuleCompiler(firstRunner).compile(root, plan, emptyList(), toolchain, outputRoot).succeeded)
        assertEquals(3, firstRunner.commands.single().count { File(it).extension == "java" && File(it).isFile })

        helper.writeText("package demo; class Helper { int value() { return 2; } }")
        val incrementalRunner = RecordingRunner()
        val result = QBuildJvmModuleCompiler(incrementalRunner).compile(root, plan, emptyList(), toolchain, outputRoot)

        assertTrue(result.succeeded)
        assertEquals(1, incrementalRunner.commands.size)
        val recompiled = incrementalRunner.commands.single().filter { File(it).isFile && File(it).extension == "java" }
            .map { File(it).name }.toSet()
        assertEquals(setOf("Helper.java", "Main.java"), recompiled)
        assertTrue(result.steps.any { it.log.contains("reutilizados: 1") })

        independent.writeText("package demo; class Independent { int count() { return 1; } }")
        val isolatedRunner = RecordingRunner()
        val isolated = QBuildJvmModuleCompiler(isolatedRunner).compile(root, plan, emptyList(), toolchain, outputRoot)
        assertTrue(isolated.succeeded)
        assertEquals(setOf("Independent.java"), isolatedRunner.commands.single()
            .filter { File(it).isFile && File(it).extension == "java" }.map { File(it).name }.toSet())
    }

    @Test
    fun `Kotlin change recompiles only its source and consumers`() {
        val root = Files.createTempDirectory("qbuild-kotlin-file-incremental").toFile()
        val sourceRoot = File(root, "app/src/main/kotlin/demo").apply { mkdirs() }
        val helper = sourceRoot.resolve("Helper.kt").apply { writeText("package demo\nclass Helper { fun value() = 1 }") }
        sourceRoot.resolve("Main.kt").writeText("package demo\nclass Main { val helper = Helper() }")
        sourceRoot.resolve("Independent.kt").writeText("package demo\nclass Independent")
        val kotlinHome = File(root, "toolchain/kotlin").apply { File(this, "lib").mkdirs() }
        File(kotlinHome, "lib/kotlin-compiler.jar").apply { parentFile.mkdirs(); writeText("compiler") }
        File(kotlinHome, "lib/kotlin-preloader.jar").writeText("preloader")
        val workspace = BuildWorkspace(1, "kotlin-file-incremental", listOf(
            BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        ))
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val outputRoot = File(root, ".qbuild")
        val toolchain = QBuildJvmToolchain("/toolchain/java", "/sdk/android.jar", kotlinHome.absolutePath)

        val firstRunner = RecordingRunner()
        assertTrue(QBuildJvmModuleCompiler(firstRunner).compile(root, plan, emptyList(), toolchain, outputRoot).succeeded)
        assertEquals(3, firstRunner.commands.single().count { File(it).extension == "kt" && File(it).isFile })

        helper.writeText("package demo\nclass Helper { fun value() = 2 }")
        val incrementalRunner = RecordingRunner()
        val result = QBuildJvmModuleCompiler(incrementalRunner).compile(root, plan, emptyList(), toolchain, outputRoot)

        assertTrue(result.succeeded)
        assertEquals(1, incrementalRunner.commands.size)
        val recompiled = incrementalRunner.commands.single().filter { File(it).isFile && File(it).extension == "kt" }
            .map { File(it).name }.toSet()
        assertEquals(setOf("Helper.kt", "Main.kt"), recompiled)
        assertTrue(incrementalRunner.commands.single().any { it.startsWith("-module-name") })
        assertTrue(result.steps.any { it.log.contains("reutilizados: 1") })
    }

    @Test
    fun `Gradle configuration change invalidates module compilation`() {
        val root = Files.createTempDirectory("qbuild-gradle-config-invalidation").toFile()
        File(root, "app/src/main/java/demo").apply { mkdirs() }.resolve("Main.java")
            .writeText("package demo; class Main {}")
        val gradle = File(root, "app/build.gradle.kts").apply { writeText("plugins { id(\"java\") }") }
        val workspace = BuildWorkspace(1, "gradle-config", listOf(
            BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        ))
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val outputRoot = File(root, ".qbuild")
        val toolchain = QBuildJvmToolchain("/toolchain/java", "/sdk/android.jar")
        assertTrue(QBuildJvmModuleCompiler(RecordingRunner()).compile(root, plan, emptyList(), toolchain, outputRoot).succeeded)

        gradle.appendText("\njava { sourceCompatibility = JavaVersion.VERSION_17 }\n")
        val runner = RecordingRunner()
        val result = QBuildJvmModuleCompiler(runner).compile(root, plan, emptyList(), toolchain, outputRoot)

        assertTrue(result.succeeded)
        assertEquals(1, runner.commands.size)
        assertTrue(result.steps.any { it.status == "INVALIDATED" })
    }
    @Test
    fun `persistent JVM state rejects class outputs outside its module classes directory`() {
        val root = Files.createTempDirectory("qbuild-state-path-guard").toFile()
        val moduleClasses = File(root, "app/classes/java").apply { mkdirs() }
        val ownedClass = File(moduleClasses, "demo/Main.class").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte()))
        }
        val source = File(root, "app/src/Main.java").apply {
            parentFile.mkdirs()
            writeText("class Main {}")
        }
        val store = JvmIncrementalStateStore(root, "app")
        val valid = JvmIncrementalState(
            configurationFingerprint = "config",
            sourceFingerprints = mapOf(source.canonicalPath to "source-hash"),
            dependencies = emptyMap(),
            outputsBySource = mapOf(source.canonicalPath to listOf(ownedClass.canonicalPath)),
            outputRootBySource = mapOf(source.canonicalPath to moduleClasses.canonicalPath),
        )

        store.write(valid)
        assertEquals(valid, store.read())

        val outside = File(root, "outside/Evil.class").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        val malicious = valid.copy(
            outputsBySource = mapOf(source.canonicalPath to listOf(outside.canonicalPath)),
        )
        kotlin.test.assertFailsWith<IllegalArgumentException> { store.write(malicious) }

        val link = File(moduleClasses, "demo/Linked.class")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        val symlinkEscape = valid.copy(
            outputsBySource = mapOf(source.canonicalPath to listOf(link.absolutePath)),
        )
        kotlin.test.assertFailsWith<IllegalArgumentException> { store.write(symlinkEscape) }
    }

}
