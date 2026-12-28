package com.amatchstudio.code.ide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CustomAgentsTest {
    private val agent = CustomAgent("Meu agente", "npm", "@eu/agente", "meu-agente")

    @Test
    fun savedAgentsComeBackUnchanged() {
        val agents = listOf(agent, CustomAgent("Outro", "pip", "outro", "outro"))
        assertEquals(agents, CustomAgents.decode(CustomAgents.encode(agents)))
        assertEquals(emptyList(), CustomAgents.decode(""))
    }

    @Test
    fun shellSyntaxIsRefused() {
        assertNull(CustomAgents.problem(agent))
        listOf("x; rm -rf /", "\u0024(id)", "a b", "-g", "").forEach { bad ->
            assertNotNull(CustomAgents.problem(agent.copy(packageName = bad)), bad)
            assertNotNull(CustomAgents.problem(agent.copy(command = bad)), bad)
        }
        assertNotNull(CustomAgents.problem(agent.copy(source = "sh")))
    }

    @Test
    fun commandsCannotRepeat() {
        assertNotNull(CustomAgents.problem(agent.copy(command = "claude")))
        assertNotNull(CustomAgents.problem(agent, listOf(agent)))
    }
}
