package com.amatchstudio.code.ai

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AgentWorkspaceFileOperationsTest {
    @Test
    fun `copies a nested directory without removing its source`() {
        val root = Files.createTempDirectory("agent-copy-test").toFile()
        try {
            val source = File(root, "source/nested").apply { mkdirs() }
            File(source, "Main.kt").writeText("fun main() = Unit")
            val destination = File(root, "copy")
            AgentWorkspaceFileOperations.copy(source.parentFile!!, destination)
            assertTrue(File(source, "Main.kt").isFile)
            assertEquals("fun main() = Unit", File(destination, "nested/Main.kt").readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `moves an entry and preserves its contents`() {
        val root = Files.createTempDirectory("agent-move-test").toFile()
        try {
            val source = File(root, "old/name.txt").apply { parentFile?.mkdirs(); writeText("value") }
            val destination = File(root, "new/name.txt")
            AgentWorkspaceFileOperations.move(source, destination)
            assertFalse(source.exists())
            assertEquals("value", destination.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `soft deletes into recovery storage`() {
        val root = Files.createTempDirectory("agent-trash-test").toFile()
        try {
            val source = File(root, "project/file.txt").apply { parentFile?.mkdirs(); writeText("recoverable") }
            val backup = AgentWorkspaceFileOperations.moveToTrash(source, File(root, "private-trash"))
            assertFalse(source.exists())
            assertEquals("recoverable", backup.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects a symbolic link nested inside a copied directory`() {
        val root = Files.createTempDirectory("agent-symlink-test").toFile()
        try {
            val source = File(root, "source").apply { mkdirs() }
            val outside = File(root, "outside.txt").apply { writeText("outside") }
            Files.createSymbolicLink(File(source, "linked.txt").toPath(), outside.toPath())

            assertFailsWith<SecurityException> {
                AgentWorkspaceFileOperations.validateTree(source) { false }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects sensitive entries and symbolic links before tree operations`() {
        val root = Files.createTempDirectory("agent-safe-tree-test").toFile()
        try {
            val source = File(root, "project").apply { mkdirs() }
            File(source, ".env").writeText("secret")
            assertFailsWith<SecurityException> {
                AgentWorkspaceFileOperations.validateTree(source) { it.name == ".env" }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
