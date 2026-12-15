package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QBuildEngineTest {
    private class SuccessfulRunner : ProcessRunner {
        val commands = mutableListOf<List<String>>()
        override fun run(command: List<String>, workingDir: File): ProcessResult {
            commands += command
            return ProcessResult(0, "compiled", "")
        }
    }

    @Test
    fun `loads QBuild manifest plans modules resolves dependencies and compiles them`() {
        val root = Files.createTempDirectory("qbuild-engine").toFile()
        File(root, "core/src/main/java/demo").apply { mkdirs() }
            .resolve("Core.java").writeText("package demo; public class Core {}")
        File(root, "app/src/main/java/demo").apply { mkdirs() }
            .resolve("Main.java").writeText("package demo; public class Main {}")
        File(root, "amatch.build.yaml").writeText(
            """
            schemaVersion: 1
            name: Integrated QBuild
            modules:
              - id: app
                path: app
                type: android-app
                namespace: demo.app
                minSdk: 26
                dependencies:
                  - project: core
                    scope: implementation
              - id: core
                path: core
                type: java-library
            """.trimIndent()
        )
        val runner = SuccessfulRunner()

        val result = QBuildEngine(runner).compileJvmModules(
            workspaceRoot = root,
            applicationModuleId = "app",
            toolchain = QBuildJvmToolchain("/toolchain/java", "/sdk/android.jar"),
        )

        assertTrue(result.jvmCompilationSucceeded)
        assertFalse(result.apkProduced)
        assertTrue(result.hasPendingAndroidPackagingInputs)
        assertEquals(listOf("core", "app"), result.plan.orderedModules.map { it.id })
        assertEquals(2, runner.commands.size)
        assertTrue(result.compilation.moduleOutputs.keys.containsAll(listOf("core", "app")))
    }
}
