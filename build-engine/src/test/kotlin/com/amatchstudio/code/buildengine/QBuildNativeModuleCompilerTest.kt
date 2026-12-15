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
}
