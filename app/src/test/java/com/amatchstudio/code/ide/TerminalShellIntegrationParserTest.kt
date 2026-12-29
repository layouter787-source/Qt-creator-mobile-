package com.amatchstudio.code.ide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalShellIntegrationParserTest {
    @Test
    fun parsesWorkingDirectoryAcrossReadBoundaries() {
        val events = mutableListOf<TerminalShellIntegrationEvent>()
        val parser = TerminalShellIntegrationParser { event -> events.add(event); Unit }

        parser.accept("\u001B]633;P;Cwd=/workspace/My ".toByteArray())
        parser.accept("Project\u0007".toByteArray())

        assertEquals("/workspace/My Project", events.single().workingDirectory)
    }

    @Test
    fun parsesCommandLifecycleAndExitCode() {
        val events = mutableListOf<TerminalShellIntegrationEvent>()
        val parser = TerminalShellIntegrationParser { event -> events.add(event); Unit }

        parser.accept("\u001B]633;C\u0007\u001B]633;D;17\u001B\\".toByteArray())

        assertEquals(true, events[0].commandRunning)
        assertEquals(false, events[1].commandRunning)
        assertEquals(17, events[1].exitCode)
    }

    @Test
    fun ignoresUntrustedOrMalformedMetadata() {
        val events = mutableListOf<TerminalShellIntegrationEvent>()
        val parser = TerminalShellIntegrationParser { event -> events.add(event); Unit }

        parser.accept("\u001B]633;P;Cwd=relative/path\u0007".toByteArray())
        parser.accept("\u001B]633;P;Cwd=/tmp\u001B".toByteArray())
        assertTrue(events.isEmpty())
    }

    @Test
    fun dropsOversizedOscWithoutEmittingPartialPath() {
        val events = mutableListOf<TerminalShellIntegrationEvent>()
        val parser = TerminalShellIntegrationParser { event -> events.add(event); Unit }
        val payload = "\u001B]633;P;Cwd=/" + "x".repeat(9000) + "\u0007"

        parser.accept(payload.toByteArray())
        assertFalse(events.any { it.workingDirectory != null })
    }

    @Test
    fun rejectsControlCharactersInWorkingDirectoryMetadata() {
        val events = mutableListOf<TerminalShellIntegrationEvent>()
        val parser = TerminalShellIntegrationParser { event -> events.add(event); Unit }

        parser.accept("\u001B]633;P;Cwd=/workspace\nforged\u0007".toByteArray())

        assertTrue(events.isEmpty())
    }

    @Test
    fun parsesFileUrlWorkingDirectory() {
        val events = mutableListOf<TerminalShellIntegrationEvent>()
        val parser = TerminalShellIntegrationParser { event -> events.add(event); Unit }

        parser.accept("\u001B]7;file://localhost/workspace/AMATCH%20Project\u0007".toByteArray())

        assertEquals("/workspace/AMATCH Project", events.single().workingDirectory)
    }

    @org.junit.Test
    fun `agent installation only accepts what agent-setup writes`() {
        val install = AgentInstall.parse("offline|add npm @a/b cmd")!!
        org.junit.Assert.assertEquals(AgentInstall.State.OFFLINE, install.state)
        org.junit.Assert.assertEquals("agent-setup reinstall npm @a/b cmd", install.reinstallCommand)
        org.junit.Assert.assertEquals("agent-setup reinstall codex", AgentInstall.parse("failed|install codex")!!.reinstallCommand)
        listOf("failed|install a; rm -rf /", "failed|remove codex", "x|install codex", "failed", "failed|install codex\nls").forEach {
            org.junit.Assert.assertNull(it, AgentInstall.parse(it))
        }
    }
}
