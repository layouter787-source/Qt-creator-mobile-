package com.amatchstudio.code.ide

/**
 * Renders the in-Ubuntu helper command used to install and verify the individual CLIs.
 *
 * The catalogue is trusted application data. Arguments supplied by the user are never
 * interpolated into shell commands; the only user input is matched against fixed IDs.
 */
internal object AgentCliSetupScriptBuilder {
    fun build(agents: List<AgentCliDefinition> = AgentCliCatalog.agents): String {
        require(agents.map { it.id }.distinct().size == agents.size) {
            "Agent CLI catalogue contains duplicate identifiers."
        }
        require(agents.all { it.id.matches(Regex("[a-z0-9][a-z0-9-]*")) }) {
            "Agent CLI identifiers must be safe shell case labels."
        }

        val agentRows = agents.joinToString("\n") { agent ->
            "  ${agent.id}: ${agent.name} (${agent.commandName})"
        }
        val installCases = agents.joinToString("\n") { agent ->
            """
                ${agent.id})
                  printf '[INSTALL] %s\n' ${shellQuote(agent.name)}
                  eval ${shellQuote(agent.installCommand)} &&
                    hash -r &&
                    eval ${shellQuote(agent.verifyCommand)}
                  ;;
            """.trimIndent()
        }
        val verifyRows = agents.joinToString("\n") { agent ->
            """
                if command -v ${shellQuote(agent.commandName)} >/dev/null 2>&1; then
                  if _amatch_version=$( ${shellQuote(agent.commandName)} --version 2>&1 ); then
                    printf '[OK] %s: %s\n' ${shellQuote(agent.name)} "${'$'}_amatch_version"
                  else
                    printf '[ERRO] %s: --version falhou: %s\n' ${shellQuote(agent.name)} "${'$'}_amatch_version"
                    failed=1
                  fi
                else
                  printf '[AUSENTE] %s (%s)\n' ${shellQuote(agent.name)} ${shellQuote(agent.commandName)}
                  failed=1
                fi
            """.trimIndent()
        }

        return """
            #!/bin/bash
            # AMATCH Studio Code — gestor de agentes CLI no Ubuntu
            set -o pipefail

            usage() {
              cat <<'AMATCH_HELP'
            Uso:
              agent-setup list
              agent-setup base
              agent-setup node
              agent-setup install <id>
              agent-setup update <id>
              agent-setup verify

            Instala um agente por vez e confirma a versão depois da instalação.
            AMATCH_HELP
            }

            verify_all() {
              local failed=0 _amatch_version
            ${verifyRows}
              return "${'$'}failed"
            }

            case "${'$'}{1:-help}" in
              list)
                cat <<'AMATCH_AGENTS'
            ${agentRows}
            AMATCH_AGENTS
                ;;
              base)
                eval ${shellQuote(AgentCliCatalog.baseTools.command)} &&
                  eval ${shellQuote(AgentCliCatalog.baseTools.verifyCommand)}
                ;;
              node)
                eval ${shellQuote(AgentCliCatalog.node22.command)} &&
                  hash -r &&
                  eval ${shellQuote(AgentCliCatalog.node22.verifyCommand)}
                ;;
              install|update)
                if [[ "${'$'}#" -ne 2 ]]; then
                  usage >&2
                  exit 64
                fi
                case "${'$'}2" in
            ${installCases}
                  *)
                    echo "Agente desconhecido. Usa: agent-setup list" >&2
                    exit 64
                    ;;
                esac
                ;;
              verify)
                verify_all
                ;;
              help|-h|--help)
                usage
                ;;
              *)
                usage >&2
                exit 64
                ;;
            esac
        """.trimIndent() + "\n"
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}
