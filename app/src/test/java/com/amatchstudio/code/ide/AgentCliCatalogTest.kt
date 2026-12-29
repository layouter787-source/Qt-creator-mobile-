package com.amatchstudio.code.ide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCliCatalogTest {
    @Test
    fun catalogueContainsRequestedAgentFamilies() {
        val ids = AgentCliCatalog.agents.map { it.id }.toSet()

        assertTrue("Codex must be available.", "codex" in ids)
        assertTrue("Claude Code must be available.", "claude-code" in ids)
        assertTrue("OpenCode must be available.", "opencode" in ids)
        assertTrue("Qwen Code must be available.", "qwen-code" in ids)
        assertTrue("Meta Muse Code must be available.", "muse-code" in ids)
        assertTrue("Antigravity CLI must be available.", "antigravity" in ids)
        assertTrue("Kimi Code CLI must be available.", "kimi-code" in ids)
        assertTrue("GitHub Copilot CLI must be available.", "github-copilot" in ids)
        assertTrue("MiniMax Code CLI must be available.", "minimax-code" in ids)
    }

    @Test
    fun everyAgentHasAnInstallAndVerificationCommand() {
        AgentCliCatalog.agents.forEach { agent ->
            assertTrue(agent.id, agent.id.isNotBlank())
            assertTrue(agent.id, agent.commandName.isNotBlank())
            assertTrue(agent.id, agent.installCommand.isNotBlank())
            assertTrue(agent.id, agent.verifyCommand.startsWith(agent.commandName))
            assertTrue(agent.id, agent.documentationUrl.startsWith("https://"))
        }
    }

    @Test
    fun agentIdsAndCommandsAreUnique() {
        val ids = AgentCliCatalog.agents.map { it.id }
        val commands = AgentCliCatalog.agents.map { it.commandName }

        assertEquals(ids.size, ids.toSet().size)
        assertEquals(commands.size, commands.toSet().size)
    }

    @Test
    fun runtimeActionsHaveVerificationCommands() {
        assertTrue(AgentCliCatalog.baseTools.command == "agent-setup base")
        assertTrue(AgentCliCatalog.agents.first { it.id == "claude-code" }.needsNode)
        assertTrue(AgentCliCatalog.node22.command == "agent-setup node")
    }

    @Test
    fun noCatalogueItemClaimsSystemdOrRealRootSupport() {
        AgentCliCatalog.agents.forEach { agent ->
            assertFalse(agent.description.contains("systemd", ignoreCase = true))
            assertFalse(agent.architectureNote.contains("root real", ignoreCase = true))
        }
    }

    @Test
    fun onlyAgentsWithoutAPublishedLogoFallBackToTheInitial() {
        val without = AgentCliCatalog.agents.map { it.id }.filter { AgentLogos.of(it) == null }
        assertEquals(listOf("auggie", "forge", "freebuff"), without)
        val images = AgentCliCatalog.agents.mapNotNull { AgentLogos.of(it.id)?.image }
        assertEquals(images.size, images.toSet().size)
    }

    @Test
    fun `sizes belong to known agents and are plausible`() {
        val ids = AgentCliCatalog.agents.map { it.id }
        AgentCliCatalog.sizes.forEach { (id, size) ->
            org.junit.Assert.assertTrue(id, id in ids && size.download in 10..600 && size.disk in 10..1500)
        }
        org.junit.Assert.assertEquals(setOf("muse-code", "antigravity", "cursor", "kiro", "mimo-code", "freebuff"), ids.toSet() - AgentCliCatalog.sizes.keys)
    }
}
