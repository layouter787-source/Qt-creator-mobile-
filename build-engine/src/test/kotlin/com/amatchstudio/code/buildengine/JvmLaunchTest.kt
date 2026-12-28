package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JvmLaunchTest {
    private val home = Files.createTempDirectory("jvm-launch").toFile()
    private val java = File(home, "bin/java")
    private val base = File(home, "lib/server/classes.jsa").apply { parentFile.mkdirs() }
    private val kotlin = listOf(java.path, "-cp", "c.jar", "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "A.kt")
    private var dumps = 0
    private val dump: (List<String>) -> Unit = { command ->
        dumps++
        File(command.last().substringAfter('=')).writeText("archive")
    }

    @Test
    fun `prepares the base archive once and keeps the original arguments`() {
        val first = JvmLaunch.tune(kotlin, dump)
        JvmLaunch.tune(kotlin, dump)
        assertEquals(1, dumps)
        assertTrue(base.isFile)
        assertTrue(first.any { it.startsWith("-XX:SharedArchiveFile=") && it.endsWith("amatch-kotlinc.jsa") })
        assertEquals(kotlin.first(), first.first())
        assertEquals(kotlin.drop(1), first.takeLast(kotlin.size - 1))
    }

    @Test
    fun `works without the archive and does not insist when it cannot be made`() {
        repeat(2) {
            val command = JvmLaunch.tune(kotlin) { dumps++ }
            assertFalse(command.any { it.startsWith("-XX:SharedArchiveFile=") })
        }
        assertEquals(1, dumps)
    }

    @Test
    fun `leaves version probes without archive and other programs untouched`() {
        assertFalse(JvmLaunch.tune(kotlin + "-version", dump).any { it.startsWith("-XX:SharedArchiveFile=") })
        val program = listOf(java.path, "-cp", "app.jar", "com.example.Main")
        assertEquals(program, JvmLaunch.tune(program, dump))
        assertEquals(listOf("/x/clang", "a.c"), JvmLaunch.tune(listOf("/x/clang", "a.c"), dump))
    }
}
