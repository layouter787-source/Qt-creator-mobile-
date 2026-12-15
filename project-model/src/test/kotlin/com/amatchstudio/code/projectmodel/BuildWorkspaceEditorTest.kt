package com.amatchstudio.code.projectmodel

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BuildWorkspaceEditorTest {
    private fun sample(name: String = "Studio: Mobile"): BuildWorkspace = BuildWorkspace(
        schemaVersion = BuildWorkspace.CURRENT_SCHEMA_VERSION,
        name = name,
        modules = listOf(
            BuildModule(
                id = "core",
                path = "modules/core",
                type = BuildModuleType.JAVA_LIBRARY,
                dependencies = listOf(
                    BuildDependency(
                        BuildDependencyKind.MAVEN,
                        "org.jetbrains.kotlin:kotlin-stdlib:2.2.21",
                        BuildDependencyScope.API,
                    ),
                ),
            ),
            BuildModule(
                id = "app",
                path = "app",
                type = BuildModuleType.ANDROID_APP,
                namespace = "com.example.studio",
                minSdk = 26,
                dependencies = listOf(
                    BuildDependency(BuildDependencyKind.PROJECT, "core"),
                ),
            ),
        ),
    )

    @Test
    fun `serialized manifest round trips without losing module data`() {
        val expected = sample()
        val parsed = BuildWorkspaceLoader.loadFromStream(
            BuildWorkspaceEditor.serialize(expected).byteInputStream(),
        )

        assertEquals(expected, parsed)
    }

    @Test
    fun `save writes a manifest that the production loader can read`() {
        val root = Files.createTempDirectory("qbuild-editor").toFile()
        try {
            BuildWorkspaceEditor.save(root, sample())
            val loaded = BuildWorkspaceLoader.loadFromFile(File(root, BuildWorkspaceLoader.FILE_NAME))
            assertEquals(sample(), loaded)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `accepts a module rooted at the workspace directory`() {
        val workspace = sample().copy(
            modules = sample().modules.map { module ->
                if (module.id == "app") module.copy(path = ".") else module
            },
        )
        workspace.validate()
        val root = Files.createTempDirectory("qbuild-root-module").toFile()
        try {
            BuildWorkspaceEditor.save(root, workspace)
            val parsed = BuildWorkspaceLoader.loadFromFile(File(root, BuildWorkspaceLoader.FILE_NAME))
            assertEquals(".", parsed.modules.first { it.id == "app" }.path)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `save rejects a module path that resolves outside the project`() {
        val root = Files.createTempDirectory("qbuild-editor-root").toFile()
        val outside = Files.createTempDirectory("qbuild-editor-outside").toFile()
        try {
            val link = File(root, "linked")
            runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }
                .getOrElse { return }
            val invalid = sample().copy(
                modules = sample().modules.map { module ->
                    if (module.id == "core") module.copy(path = "linked/core") else module
                },
            )
            assertFailsWith<IllegalArgumentException> { BuildWorkspaceEditor.save(root, invalid) }
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
