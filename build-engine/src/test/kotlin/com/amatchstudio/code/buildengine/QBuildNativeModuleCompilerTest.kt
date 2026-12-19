package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QBuildNativeModuleCompilerTest {
    private class RecordingRunner : ProcessRunner {
        val commands = mutableListOf<List<String>>()
        var failAt: Int? = null

        override fun run(command: List<String>, workingDir: File): ProcessResult {
            commands += command
            val failed = failAt == commands.size
            if (!failed) {
                val outputIndex = command.indexOf("-o")
                if (outputIndex >= 0 && outputIndex + 1 < command.size) {
                    File(command[outputIndex + 1]).apply {
                        parentFile?.mkdirs()
                        writeText("native-output")
                    }
                }
                val dependencyIndex = command.indexOf("-MF")
                if (dependencyIndex >= 0 && dependencyIndex + 1 < command.size) {
                    val sourceIndex = command.indexOf("-c") + 1
                    val source = File(command[sourceIndex])
                    val quotedIncludes = Regex("#include\\s+\"([^\"]+)\"")
                        .findAll(source.readText()).map { it.groupValues[1] }
                    val includeDirectories = command.windowed(2)
                        .filter { it[0] == "-I" }.map { File(it[1]) }
                    val dependencies = listOf(source) + quotedIncludes.mapNotNull { include ->
                        (listOf(source.parentFile) + includeDirectories).map { File(it, include) }
                            .firstOrNull(File::isFile)
                    }
                    fun escape(file: File) = file.absolutePath.replace("\\", "\\\\").replace(" ", "\\ ")
                    File(command[dependencyIndex + 1]).apply {
                        parentFile?.mkdirs()
                        writeText("${escape(File(command[command.indexOf("-o") + 1]))}: ${dependencies.joinToString(" ", transform = ::escape)}\n")
                    }
                    File(command[command.indexOf("-o") + 1]).writeText(
                        dependencies.joinToString("\n") { it.readText() },
                    )
                } else if (command.contains("-shared")) {
                    val objectContents = command.filter { it.endsWith(".o") && File(it).isFile }
                        .joinToString("\n") { File(it).readText() }
                    File(command[command.indexOf("-o") + 1]).writeText(objectContents)
                }
            }
            return ProcessResult(if (failed) 1 else 0, if (failed) "" else "ok", if (failed) "native compiler error" else "")
        }
    }

    @Test
    fun `compiles every native source then links one shared library per module`() {
        val root = Files.createTempDirectory("qbuild-native").toFile()
        val cpp = File(root, "app/src/main/cpp").apply { mkdirs() }
        val include = File(cpp, "include").apply { mkdirs() }
        File(include, "common.h").writeText("#pragma once")
        val first = File(cpp, "first.cpp").apply { writeText("#include \"common.h\"\nint first() { return 1; }") }
        val second = File(cpp, "second.cpp").apply { writeText("int second() { return 2; }") }
        val module = BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26)
        val sources = QBuildModuleSourceScanner.scan(root, module)
        val moduleOutput = QBuildModuleOutput("app", File(root, ".qbuild/app/classes"), sources)
        val runner = RecordingRunner()

        val result = QBuildNativeModuleCompiler(runner).compile(
            mapOf("app" to moduleOutput),
            NdkConfig("/ndk/bin/clang", "/ndk/sysroot", "arm64-v8a", 26),
            File(root, ".qbuild-native"),
        )

        assertTrue(result.succeeded)
        assertEquals(3, runner.commands.size)
        assertEquals(2, result.moduleOutputs.getValue("app").objectFiles.size)
        assertTrue(result.moduleOutputs.getValue("app").sharedLibrary.path.endsWith("libapp.so"))
        assertTrue(runner.commands[0].contains("-I"))
        assertTrue(runner.commands[0].contains(include.absolutePath))
        assertTrue(runner.commands[2].contains("-shared"))
        assertTrue(runner.commands[2].contains("--target=aarch64-linux-android26"))
        val firstRelative = first.relativeTo(File(root, "app")).invariantSeparatorsPath
        val expectedFirstObject = "first-" + firstRelative.hashCode().toUInt().toString(16) + ".o"
        assertTrue(result.moduleOutputs.getValue("app").objectFiles.any { it.name == expectedFirstObject })
        assertTrue(result.moduleOutputs.getValue("app").sharedLibrary.isFile)
        assertTrue(second.isFile)
    }

    @Test
    fun `links native module dependencies before the consuming application`() {
        val root = Files.createTempDirectory("qbuild-native-dependencies").toFile()
        val coreRoot = File(root, "core")
        val coreCpp = File(coreRoot, "src/main/cpp").apply { mkdirs() }
        val coreInclude = File(coreCpp, "include").apply { mkdirs() }
        File(coreInclude, "core_api.h").writeText("#pragma once\nint core_value();")
        File(coreCpp, "core.cpp").writeText("#include \"core_api.h\"\nint core_value() { return 7; }")

        val appRoot = File(root, "app")
        val appCpp = File(appRoot, "src/main/cpp").apply { mkdirs() }
        File(appCpp, "main.cpp").writeText("#include \"core_api.h\"\nint app_value() { return core_value(); }")

        val coreSources = QBuildModuleSourceScanner.scan(
            root, BuildModule("core", "core", BuildModuleType.NATIVE_LIBRARY),
        )
        val appSources = QBuildModuleSourceScanner.scan(
            root, BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26),
        )
        val outputs = linkedMapOf(
            "core" to QBuildModuleOutput("core", File(root, ".qbuild/core/classes"), coreSources, coreRoot),
            "app" to QBuildModuleOutput("app", File(root, ".qbuild/app/classes"), appSources, appRoot),
        )
        val runner = RecordingRunner()

        val result = QBuildNativeModuleCompiler(runner).compile(
            outputs,
            NdkConfig("/ndk/bin/clang", "/ndk/sysroot", "arm64-v8a", 26),
            File(root, ".qbuild-native"),
            moduleDependencies = mapOf("app" to listOf("core")),
        )

        assertTrue(result.succeeded)
        assertEquals(4, runner.commands.size)
        assertTrue(runner.commands[2].contains(coreInclude.absolutePath))
        assertTrue(runner.commands[3].contains(result.moduleOutputs.getValue("core").sharedLibrary.absolutePath))
        assertTrue(result.moduleOutputs.getValue("app").sharedLibrary.isFile)
    }

    @Test
    fun `stops before linking when native compilation fails`() {
        val root = Files.createTempDirectory("qbuild-native-fail").toFile()
        File(root, "app/src/main/cpp").apply { mkdirs() }
            .resolve("native.cpp").writeText("int native() { return 1; }")
        val sources = QBuildModuleSourceScanner.scan(
            root, BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26)
        )
        val runner = RecordingRunner().apply { failAt = 1 }

        val result = QBuildNativeModuleCompiler(runner).compile(
            mapOf("app" to QBuildModuleOutput("app", File(root, "classes"), sources)),
            NdkConfig("/ndk/bin/clang", "/ndk/sysroot"),
            File(root, ".qbuild-native"),
        )

        assertFalse(result.succeeded)
        assertEquals(1, runner.commands.size)
        assertTrue(result.moduleOutputs.isEmpty())
    }

    @Test
    fun `reuses native outputs across sessions and recompiles only changed source or header consumers`() {
        val root = Files.createTempDirectory("qbuild-native-incremental").toFile()
        val cpp = File(root, "app/src/main/cpp").apply { mkdirs() }
        val header = File(cpp, "value.h").apply { writeText("#define VALUE 1") }
        val first = File(cpp, "first.cpp").apply { writeText("#include \"value.h\"\nint first() { return VALUE; }") }
        val second = File(cpp, "second.cpp").apply { writeText("int second() { return 2; }") }
        val module = BuildModule("app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26)
        val sources = QBuildModuleSourceScanner.scan(root, module)
        val outputs = mapOf("app" to QBuildModuleOutput("app", File(root, ".qbuild/app/classes"), sources))
        val ndk = NdkConfig("/ndk/bin/clang", "/ndk/sysroot", apiLevel = 26)
        val nativeOutput = File(root, ".qbuild-native")

        val firstRunner = RecordingRunner()
        val firstBuild = QBuildNativeModuleCompiler(firstRunner).compile(outputs, ndk, nativeOutput)
        assertTrue(firstBuild.succeeded)
        assertEquals(3, firstRunner.commands.size)

        val unchangedRunner = RecordingRunner()
        val unchanged = QBuildNativeModuleCompiler(unchangedRunner).compile(outputs, ndk, nativeOutput)
        assertTrue(unchanged.succeeded)
        assertEquals(0, unchangedRunner.commands.size)
        assertTrue(unchanged.steps.all { it.status == "UP-TO-DATE" })

        second.writeText("int second() { return 3; }")
        val oneFileRunner = RecordingRunner()
        val oneFile = QBuildNativeModuleCompiler(oneFileRunner).compile(outputs, ndk, nativeOutput)
        assertTrue(oneFile.succeeded)
        assertEquals(2, oneFileRunner.commands.size, "one source compile plus relink")
        assertEquals(1, oneFile.steps.count { it.stepName.startsWith("qbuild-native-compile") && it.status == "RECOMPILED" })

        header.writeText("#define VALUE 4")
        val headerRunner = RecordingRunner()
        val headerBuild = QBuildNativeModuleCompiler(headerRunner).compile(outputs, ndk, nativeOutput)
        assertTrue(headerBuild.succeeded)
        assertEquals(2, headerRunner.commands.size, "only the header consumer plus relink")
        val headerCompileStates = headerBuild.steps.filter { it.stepName.startsWith("qbuild-native-compile:") }
        assertEquals("qbuild-native-compile:app:first.cpp", headerCompileStates.first().stepName)
        assertEquals("RECOMPILED", headerCompileStates.first().status)
        assertEquals("UP-TO-DATE", headerCompileStates[1].status)
    }
}
