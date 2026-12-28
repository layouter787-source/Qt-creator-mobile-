package com.amatchstudio.code.ide

/**
 * Gera o comando `agent-setup` do Ubuntu, que instala e verifica os agentes CLI.
 *
 * Cada instalação prepara sozinha o que lhe falta (certificados, curl, Git, Node.js): o Ubuntu Base
 * vem sem nada disso. O argumento do utilizador só é comparado com ids fixos, nunca interpolado.
 */
internal object AgentCliSetupScriptBuilder {
    fun build(agents: List<AgentCliDefinition> = AgentCliCatalog.agents): String {
        require(agents.map { it.id }.distinct().size == agents.size) {
            "Agent CLI catalogue contains duplicate identifiers."
        }
        require(agents.all { it.id.matches(Regex("[a-z0-9][a-z0-9-]*")) }) {
            "Agent CLI identifiers must be safe shell case labels."
        }
        val quote = UbuntuRuntimeScripts::shellQuote
        val rows = agents.joinToString("\n") { "    ${quote("${it.id}|${it.name}|${it.commandName}")}" }
        val cases = agents.joinToString("\n") { agent ->
            val runtime = if (agent.needsNode) "ensure_node" else if (agent.needsUv) "ensure_uv" else "ensure_base"
            """
            |    ${agent.id})
            |      title ${quote(agent.name)}
            |      $runtime
            |      ${agent.installCommand}
            |      check_version ${quote(agent.name)} ${quote(agent.commandName)}
            |      ;;
            """.trimMargin()
        }
        return TEMPLATE
            .replace("@ROWS@", rows)
            .replace("@CASES@", cases)
            .replace("@BASE_PACKAGES@", AgentCliCatalog.BASE_PACKAGES)
            .replace("@BUILD_PACKAGES@", AgentCliCatalog.BUILD_PACKAGES)
            .replace("@D@", "$")
    }

    private val TEMPLATE = """
        |#!/bin/bash
        |# AMATCH Studio Code — gestor de agentes CLI no Ubuntu
        |set -eo pipefail
        |export DEBIAN_FRONTEND=noninteractive
        |NODE_MAJOR=22
        |
        |AGENTS=(
        |@ROWS@
        |)
        |
        |title() { printf '\n\033[1;38;5;79m▸ %s\033[0m\n' "@D@1"; }
        |fail() { printf '\033[1;31m[ERRO]\033[0m %s\n' "@D@1" >&2; exit 1; }
        |
        |usage() {
        |  cat <<'AMATCH_HELP'
        |Uso:
        |  agent-setup list              agentes disponíveis
        |  agent-setup install <id>      instala (com tudo o que for preciso)
        |  agent-setup update <id>       atualiza
        |  agent-setup add npm|pip <pacote> <comando>
        |                                instala um agente que não está na lista
        |  agent-setup verify            mostra as versões instaladas
        |  agent-setup base | build | node
        |AMATCH_HELP
        |}
        |
        |apt_install() {
        |  # Duas instalações ao mesmo tempo esperam uma pela outra em vez de falharem.
        |  exec 9>/tmp/agent-setup-apt.lock
        |  flock -w 900 9 || true
        |  dpkg --configure -a >/dev/null 2>&1 || true
        |  apt-get update -q || fail "Sem acesso aos repositórios Ubuntu. Verifica a ligação à Internet."
        |  apt-get install -y -q "@D@@" || fail "O apt não conseguiu instalar: @D@*"
        |  exec 9>&-
        |}
        |
        |ensure_base() {
        |  if command -v curl >/dev/null && command -v git >/dev/null && command -v gh >/dev/null && command -v rg >/dev/null && command -v bzip2 >/dev/null &&
        |     [ -s /etc/ssl/certs/ca-certificates.crt ]; then return 0; fi
        |  title "Ferramentas base"
        |  apt_install @BASE_PACKAGES@
        |}
        |
        |node_ready() {
        |  command -v npm >/dev/null 2>&1 &&
        |    node -e "process.exit(parseInt(process.versions.node) >= @D@NODE_MAJOR ? 0 : 1)" 2>/dev/null
        |}
        |
        |# Pacote oficial do nodejs.org, verificado por SHA-256.
        |ensure_node() {
        |  ensure_base
        |  if node_ready; then return 0; fi
        |  local arch base sums file expected work
        |  case "@D@(uname -m)" in
        |    aarch64|arm64) arch=arm64 ;;
        |    x86_64|amd64) arch=x64 ;;
        |    *) fail "Arquitetura não suportada pelo Node.js: @D@(uname -m)" ;;
        |  esac
        |  title "Node.js @D@NODE_MAJOR"
        |  base="https://nodejs.org/dist/latest-v@D@{NODE_MAJOR}.x"
        |  work=@D@(mktemp -d)
        |  curl -fsSL --retry 3 "@D@base/SHASUMS256.txt" -o "@D@work/sums" || fail "Não foi possível contactar nodejs.org."
        |  file=@D@(grep -oE "node-v[0-9.]+-linux-@D@{arch}\.tar\.xz" "@D@work/sums" | head -n 1)
        |  expected=@D@(grep " @D@file@D@" "@D@work/sums" | cut -d' ' -f1)
        |  [ -n "@D@file" ] && [ -n "@D@expected" ] || fail "Versão do Node.js não encontrada."
        |  curl -fL --retry 3 --progress-bar "@D@base/@D@file" -o "@D@work/@D@file" || fail "Download do Node.js falhou."
        |  echo "@D@expected  @D@work/@D@file" | sha256sum -c --quiet || fail "O Node.js descarregado está corrompido."
        |  tar -xJf "@D@work/@D@file" -C /usr/local --strip-components=1 --no-same-owner \
        |    --exclude='*/CHANGELOG.md' --exclude='*/LICENSE' --exclude='*/README.md' || fail "Extração do Node.js falhou."
        |  rm -rf "@D@work"
        |  hash -r
        |  node_ready || fail "O Node.js foi instalado mas não executa neste aparelho."
        |  printf 'node %s · npm %s\n' "@D@(node --version)" "@D@(npm --version)"
        |}
        |
        |# Os agentes em Python ficam cada um no seu ambiente, geridos pelo uv.
        |ensure_uv() {
        |  ensure_base
        |  command -v uv >/dev/null 2>&1 && return 0
        |  title "uv (Python)"
        |  command -v pip3 >/dev/null 2>&1 || apt_install python3-pip
        |  pip3 install --quiet --break-system-packages --root-user-action=ignore uv || fail "O uv não pôde ser instalado."
        |  hash -r
        |}
        |
        |# A cópia em paralelo falha de vez em quando dentro do proot: repete-se uma a uma.
        |uv_tool() {
        |  uv tool install --force --upgrade --link-mode=copy "@D@@" ||
        |    UV_CONCURRENT_INSTALLS=1 uv tool install --force --upgrade --link-mode=copy "@D@@"
        |}
        |
        |npm_global() { npm install -g --no-fund --no-audit --loglevel=error "@D@@"; }
        |
        |check_version() {
        |  local version
        |  hash -r
        |  export PATH="@D@HOME/.local/bin:@D@PATH"
        |  command -v "@D@2" >/dev/null 2>&1 || fail "@D@1: o instalador terminou mas '@D@2' não existe."
        |  version=@D@("@D@2" --version 2>&1) || fail "@D@1 não executa neste aparelho: @D@(printf '%s' "@D@version" | tail -n 3)"
        |  version=@D@(printf '%s\n' "@D@version" | grep -vE '^Picked up |^Downloading |^[[:space:]]*@D@' | sed -n 1p)
        |  printf '\033[1;32m[OK]\033[0m %s — %s\nEscreve \033[1m%s\033[0m para começar.\n' "@D@1" "@D@version" "@D@2"
        |}
        |
        |install_agent() {
        |  case "@D@1" in
        |@CASES@
        |    *) echo "Agente desconhecido. Usa: agent-setup list" >&2; exit 64 ;;
        |  esac
        |}
        |
        |add_custom() {
        |  local kind="@D@1" package="@D@2" command="@D@3"
        |  [[ "@D@package" =~ ^@?[A-Za-z0-9][A-Za-z0-9._/@-]*@D@ ]] || fail "Nome de pacote inválido: @D@package"
        |  [[ "@D@command" =~ ^[A-Za-z0-9][A-Za-z0-9._-]*@D@ ]] || fail "Nome de comando inválido: @D@command"
        |  case "@D@kind" in
        |    npm) ensure_node; npm_global "@D@package" ;;
        |    pip) ensure_uv; uv_tool "@D@package" ;;
        |    *) usage >&2; exit 64 ;;
        |  esac
        |  check_version "@D@package" "@D@command"
        |}
        |
        |verify_all() {
        |  local row id name command version failed=0
        |  for row in "@D@{AGENTS[@]}"; do
        |    IFS='|' read -r id name command <<<"@D@row"
        |    if ! command -v "@D@command" >/dev/null 2>&1; then
        |      printf '[AUSENTE] %s (%s)\n' "@D@name" "@D@id"
        |    elif version=@D@("@D@command" --version 2>&1 | head -n 1); then
        |      printf '[OK] %s: %s\n' "@D@name" "@D@version"
        |    else
        |      printf '[ERRO] %s: %s\n' "@D@name" "@D@version"
        |      failed=1
        |    fi
        |  done
        |  return "@D@failed"
        |}
        |
        |case "@D@{1:-help}" in
        |  list)
        |    for row in "@D@{AGENTS[@]}"; do
        |      IFS='|' read -r id name command <<<"@D@row"
        |      printf '%-16s %s (%s)\n' "@D@id" "@D@name" "@D@command"
        |    done ;;
        |  base) ensure_base ;;
        |  build) ensure_base; apt_install @BUILD_PACKAGES@ ;;
        |  node) ensure_node ;;
        |  install|update)
        |    if [ "@D@#" -ne 2 ]; then usage >&2; exit 64; fi
        |    install_agent "@D@2" ;;
        |  add)
        |    if [ "@D@#" -ne 4 ]; then usage >&2; exit 64; fi
        |    add_custom "@D@2" "@D@3" "@D@4" ;;
        |  verify) verify_all ;;
        |  help|-h|--help) usage ;;
        |  *) usage >&2; exit 64 ;;
        |esac
        |
    """.trimMargin()
}
