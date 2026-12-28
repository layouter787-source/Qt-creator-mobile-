package com.amatchstudio.code.ide

/** Agente acrescentado pelo utilizador; [source] é "npm" ou "pip". */
internal data class CustomAgent(val name: String, val source: String, val packageName: String, val command: String) {
    val installLine: String get() = "agent-setup add $source $packageName $command"
}

/** Validação e formato guardado dos agentes do utilizador: um por linha, campos separados por tabulação. */
internal object CustomAgents {
    private val PACKAGE = Regex("@?[A-Za-z0-9][A-Za-z0-9._/@-]*")
    private val COMMAND = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

    /** Mensagem de erro, ou null se o agente puder ser guardado. Os campos seguem para uma linha de comandos. */
    fun problem(agent: CustomAgent, existing: List<CustomAgent> = emptyList()): String? = when {
        agent.name.isBlank() -> "Escreve um nome."
        agent.source != "npm" && agent.source != "pip" -> "Escolhe npm ou pip."
        !PACKAGE.matches(agent.packageName) -> "O nome do pacote não é válido."
        !COMMAND.matches(agent.command) -> "O comando não é válido."
        AgentCliCatalog.agents.any { it.commandName == agent.command } || existing.any { it.command == agent.command } ->
            "Já existe um agente com o comando ${agent.command}."
        else -> null
    }

    fun encode(agents: List<CustomAgent>): String = agents.joinToString("\n") {
        listOf(it.name.replace(Regex("\\s+"), " ").trim(), it.source, it.packageName, it.command).joinToString("\t")
    }

    fun decode(value: String): List<CustomAgent> = value.lines().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size != 4) return@mapNotNull null
        CustomAgent(parts[0], parts[1], parts[2], parts[3]).takeIf { problem(it) == null }
    }
}
