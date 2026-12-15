package com.amatchstudio.code.projectmodel

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BuildWorkspaceLoaderTest {
    private val yaml = """
        schemaVersion: 1
        name: Loja Modular
        modules:
          - id: core
            path: core
            type: java-library
            dependencies:
              - maven: org.jetbrains.kotlin:kotlin-stdlib:2.2.21
                scope: api
          - id: app
            path: app
            type: android-app
            namespace: com.example.store
            minSdk: 26
            dependencies:
              - project: core
                scope: implementation
              - maven: androidx.core:core-ktx:1.15.0
                scope: implementation
              - file: libs/local-helper.jar
                scope: compileOnly
    """.trimIndent()

    @Test
    fun `parses an Android app with project Maven and file dependencies`() {
        val workspace = BuildWorkspaceLoader.loadFromStream(yaml.byteInputStream())

        assertEquals("Loja Modular", workspace.name)
        assertEquals(listOf("core", "app"), workspace.modules.map { it.id })
        assertEquals(BuildModuleType.ANDROID_APP, workspace.modules[1].type)
        assertEquals(BuildDependencyKind.PROJECT, workspace.modules[1].dependencies[0].kind)
        assertEquals("androidx.core:core-ktx:1.15.0", workspace.modules[1].dependencies[1].notation)
        assertEquals(BuildDependencyScope.COMPILE_ONLY, workspace.modules[1].dependencies[2].scope)
    }

    @Test
    fun `loads an existing workspace using the previous manifest filename`() {
        val root = Files.createTempDirectory("amatch-workspace").toFile()
        try {
            File(root, BuildWorkspaceLoader.LEGACY_FILE_NAME).writeText(yaml)
            val workspace = BuildWorkspaceLoader.loadFromFile(File(root, BuildWorkspaceLoader.FILE_NAME))
            assertEquals("Loja Modular", workspace.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects an unsupported schema version`() {
        val invalid = yaml.replace("schemaVersion: 1", "schemaVersion: 99")
        assertFailsWith<ProjectModelException> {
            BuildWorkspaceLoader.loadFromStream(invalid.byteInputStream())
        }
    }

    @Test
    fun `rejects a dynamic Maven version to keep builds reproducible`() {
        val invalid = yaml.replace("core-ktx:1.15.0", "core-ktx:+")
        assertFailsWith<ProjectModelException> {
            BuildWorkspaceLoader.loadFromStream(invalid.byteInputStream())
        }
    }

    @Test
    fun `rejects a missing project module reference`() {
        val invalid = yaml.replace("project: core", "project: missing")
        assertFailsWith<ProjectModelException> {
            BuildWorkspaceLoader.loadFromStream(invalid.byteInputStream())
        }
    }

    @Test
    fun `rejects module paths that escape workspace root`() {
        val root = Files.createTempDirectory("qbuild-workspace").toFile()
        try {
            val manifest = File(root, BuildWorkspaceLoader.FILE_NAME)
            manifest.writeText(yaml.replace("path: core", "path: ../outside"))
            assertFailsWith<ProjectModelException> { BuildWorkspaceLoader.loadFromFile(manifest) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects dependency paths that escape workspace root`() {
        val root = Files.createTempDirectory("qbuild-workspace").toFile()
        try {
            val manifest = File(root, BuildWorkspaceLoader.FILE_NAME)
            manifest.writeText(yaml.replace("file: libs/local-helper.jar", "file: ../../secret.jar"))
            assertFailsWith<ProjectModelException> { BuildWorkspaceLoader.loadFromFile(manifest) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `validates module folders against canonical workspace root`() {
        val root = Files.createTempDirectory("qbuild-workspace").toFile()
        val outside = Files.createTempDirectory("qbuild-outside").toFile()
        try {
            val link = File(root, "linked")
            runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.onFailure {
                // Sistemas sem permissoes para symlinks continuam cobertos pelo teste de ../.
                return@onFailure
            }
            if (link.exists()) {
                val manifest = File(root, BuildWorkspaceLoader.FILE_NAME)
                manifest.writeText(yaml.replace("path: core", "path: linked"))
                assertFailsWith<ProjectModelException> { BuildWorkspaceLoader.loadFromFile(manifest) }
            } else {
                assertTrue(true)
            }
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
