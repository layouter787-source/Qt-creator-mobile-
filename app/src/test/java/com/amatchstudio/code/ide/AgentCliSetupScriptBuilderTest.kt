package com.amatchstudio.code.ide

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentCliSetupScriptBuilderTest {
    @Test
    fun scriptContainsEveryCatalogueEntryAndCommand() {
        val script = AgentCliSetupScriptBuilder.build()

        AgentCliCatalog.agents.forEach { agent ->
            assertContains(script, "${agent.id})")
            assertContains(script, agent.installCommand)
            assertContains(script, "check_version '${agent.name}' '${agent.commandName}'")
        }
    }

    @Test
    fun scriptHasIndependentInstallAndUpdateCommands() {
        val script = AgentCliSetupScriptBuilder.build()

        assertContains(script, "agent-setup install <id>")
        assertContains(script, "agent-setup update <id>")
        assertContains(script, "case \"\u0024{1:-help}\" in")
    }

    @Test
    fun verificationReportsMissingAndFailedCommandsInsteadOfPassingThem() {
        val script = AgentCliSetupScriptBuilder.build()

        assertContains(script, "[AUSENTE]")
        assertContains(script, "[ERRO]")
        assertContains(script, "[OK]")
        assertContains(script, "return \"\u0024failed\"")
    }

    @Test
    fun generatedScriptIsValidBash() {
        val bashAvailable = runCatching {
            ProcessBuilder("bash", "--version").start().waitFor() == 0
        }.getOrDefault(false)
        if (!bashAvailable) return

        val scriptFile = java.nio.file.Files.createTempFile("amatch-agent-setup", ".sh").toFile()
        try {
            scriptFile.writeText(AgentCliSetupScriptBuilder.build())
            val process = ProcessBuilder("bash", "-n", scriptFile.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            assertTrue(exitCode == 0, "Generated agent-setup script is invalid Bash: $output")
        } finally {
            scriptFile.delete()
        }
    }

    @Test
    fun shellQuotingEscapesNamesAndInstallArguments() {
        val custom = listOf(
            AgentCliCatalog.agents.first().copy(
                id = "test-agent",
                name = "Test Agent's CLI",
                commandName = "test-agent",
                installCommand = "printf '%s' \"hello world's\"",
                verifyCommand = "test-agent --version",
            ),
        )

        val script = AgentCliSetupScriptBuilder.build(custom)

        assertTrue(script.contains("Test Agent"))
        assertFalse(script.contains("Test Agent's CLI)"))
        assertContains(script, "test-agent)")
    }

    @Test
    fun onlyUvVersionsThatWorkInsideProotAreAccepted() {
        val function = AgentCliSetupScriptBuilder.build().substringAfter("uv_ready() {").substringBefore("\n}")
        fun accepts(version: String) = ProcessBuilder(
            "bash", "-c", "uv() { echo 'uv $version (aarch64-unknown-linux-gnu)'; }\nuv_ready() {$function\n}\nuv_ready",
        ).start().waitFor() == 0
        assertTrue(accepts("0.13.17"))
        assertTrue(accepts("0.9.30"))
        assertFalse(accepts("0.14.0"))
        assertFalse(accepts("1.0.0"))
    }
}
