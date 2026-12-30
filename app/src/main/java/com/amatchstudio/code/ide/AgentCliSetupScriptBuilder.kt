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
        val removals = agents.joinToString("\n") { agent ->
            val words = agent.installCommand.substringAfter("npm_global ", "").ifEmpty { agent.installCommand.substringAfter("uv_tool ", "") }
            val pkg = words.split(' ').first { !it.startsWith("-") }.removeSuffix("@latest")
            val action = when {
                "npm_global " in agent.installCommand -> "remove_npm ${quote(pkg)}"
                agent.needsUv -> "remove_uv ${quote(pkg)}"
                else -> "remove_program ${quote(agent.commandName)}"
            }
            "      ${agent.id}) $action ;;"
        }
        return TEMPLATE
            .replace("@ROWS@", rows)
            .replace("@CASES@", cases)
            .replace("@REMOVALS@", removals)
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
        |  agent-setup remove <id>       apaga o agente (as contas ficam)
        |  agent-setup reinstall <id>    apaga e instala de novo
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
        |  apt-get -o Acquire::Retries=3 update -q || fail "Sem acesso aos repositórios Ubuntu. Verifica a ligação à Internet."
        |  apt-get -o Acquire::Retries=3 install -y -q "@D@@" || fail "O apt não conseguiu instalar: @D@*"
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
        |  # Pasta fixa: um download interrompido continua de onde ficou.
        |  work=/var/cache/amatch-node
        |  mkdir -p "@D@work"
        |  curl -fsSL --retry 3 "@D@base/SHASUMS256.txt" -o "@D@work/sums" || fail "Não foi possível contactar nodejs.org."
        |  file=@D@(grep -oE "node-v[0-9.]+-linux-@D@{arch}\.tar\.xz" "@D@work/sums" | head -n 1)
        |  expected=@D@(grep " @D@file@D@" "@D@work/sums" | cut -d' ' -f1)
        |  [ -n "@D@file" ] && [ -n "@D@expected" ] || fail "Versão do Node.js não encontrada."
        |  if ! echo "@D@expected  @D@work/@D@file" | sha256sum -c --status 2>/dev/null; then
        |    curl -fL --retry 3 -C - --progress-bar "@D@base/@D@file" -o "@D@work/@D@file" || fail "Download do Node.js falhou."
        |    echo "@D@expected  @D@work/@D@file" | sha256sum -c --quiet || { rm -f "@D@work/@D@file"; fail "O Node.js descarregado está corrompido."; }
        |  fi
        |  tar -xJf "@D@work/@D@file" -C /usr/local --strip-components=1 --no-same-owner \
        |    --exclude='*/CHANGELOG.md' --exclude='*/LICENSE' --exclude='*/README.md' || fail "Extração do Node.js falhou."
        |  rm -rf "@D@work"
        |  hash -r
        |  node_ready || fail "O Node.js foi instalado mas não executa neste aparelho."
        |  printf 'node %s · npm %s\n' "@D@(node --version)" "@D@(npm --version)"
        |}
        |
        |# O uv 0.14 cria hard links numa pasta a que depois muda o nome. O Android não os permite e o PRoot
        |# troca-os por atalhos com o caminho antigo: os pacotes ficavam ilegíveis ("No such file").
        |uv_ready() {
        |  command -v uv >/dev/null 2>&1 &&
        |    uv --version | awk '{ split(@D@2, v, "."); exit !(v[1] == 0 && v[2] < 14) }'
        |}
        |
        |# Os agentes em Python ficam cada um no seu ambiente, geridos pelo uv.
        |ensure_uv() {
        |  ensure_base
        |  if uv_ready; then return 0; fi
        |  title "uv (Python)"
        |  # A cache da versão nova só tem atalhos partidos.
        |  rm -rf -- "@D@HOME/.cache/uv" || true
        |  command -v pip3 >/dev/null 2>&1 || apt_install python3-pip
        |  pip3 install --quiet --break-system-packages --root-user-action=ignore 'uv<0.14' || fail "O uv não pôde ser instalado."
        |  hash -r
        |}
        |
        |# A cópia em paralelo falha de vez em quando dentro do proot: repete-se uma a uma.
        |uv_tool() {
        |  uv tool install --force --upgrade --link-mode=copy "@D@@" ||
        |    UV_CONCURRENT_INSTALLS=1 uv tool install --force --upgrade --link-mode=copy "@D@@"
        |}
        |
        |npm_root() { npm root -g 2>/dev/null || echo /usr/local/lib/node_modules; }
        |
        |# Uma instalação cortada deixa pastas temporárias que fazem a seguinte falhar com ENOTEMPTY.
        |npm_leftovers() {
        |  local path
        |  path="@D@(npm_root)/@D@1"
        |  rm -rf -- "@D@(dirname "@D@path")/.@D@(basename "@D@path")-"????????
        |}
        |
        |npm_global() {
        |  npm_leftovers "@D@{1%@latest}"
        |  # O limite do npm conta o ficheiro inteiro: 5 minutos não chegam numa ligação lenta.
        |  npm install -g --no-fund --no-audit --loglevel=error --fetch-timeout=1800000 --fetch-retries=5 "@D@@"
        |}
        |
        |remove_npm() {
        |  local path link
        |  path="@D@(npm_root)/@D@1"
        |  command -v npm >/dev/null 2>&1 && npm uninstall -g --loglevel=error "@D@1" >/dev/null 2>&1 || true
        |  rm -rf -- "@D@path"
        |  npm_leftovers "@D@1"
        |  for link in /usr/local/bin/*; do
        |    if [ -L "@D@link" ] && [ ! -e "@D@link" ]; then
        |      case "@D@(readlink "@D@link")" in *"/node_modules/@D@1/"*) rm -f -- "@D@link" ;; esac
        |    fi
        |  done
        |  rm -rf -- "@D@HOME/.npm/_cacache"
        |}
        |
        |remove_uv() {
        |  command -v uv >/dev/null 2>&1 || return 0
        |  uv tool uninstall "@D@1" >/dev/null 2>&1 || true
        |  uv cache clean >/dev/null 2>&1 || true
        |}
        |
        |# Agentes com instalador próprio: o programa e a pasta da sua versão, nunca as contas ou definições.
        |remove_program() {
        |  local link target
        |  link="@D@HOME/.local/bin/@D@1"
        |  [ -e "@D@link" ] || [ -L "@D@link" ] || return 0
        |  target=@D@(readlink -f "@D@link" || true)
        |  rm -f -- "@D@link"
        |  case "@D@target" in
        |    "@D@HOME"/.local/share/*/versions/*/*) rm -rf -- "@D@(dirname "@D@target")" ;;
        |    "@D@HOME"/*) rm -f -- "@D@target" ;;
        |  esac
        |}
        |
        |remove_agent() {
        |  title "Apagar"
        |  if [ "@D@#" -eq 3 ]; then
        |    check_custom "@D@2" "@D@3"
        |    case "@D@1" in
        |      npm) remove_npm "@D@2" ;;
        |      pip) remove_uv "@D@2" ;;
        |      *) usage >&2; exit 64 ;;
        |    esac
        |  else
        |    case "@D@1" in
        |@REMOVALS@
        |      *) echo "Agente desconhecido. Usa: agent-setup list" >&2; exit 64 ;;
        |    esac
        |  fi
        |  printf 'Apagado. As tuas contas e definições ficaram guardadas.\n'
        |}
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
        |check_custom() {
        |  [[ "@D@1" =~ ^@?[A-Za-z0-9][A-Za-z0-9._/@-]*@D@ && "@D@1" != *..* ]] || fail "Nome de pacote inválido: @D@1"
        |  [[ "@D@2" =~ ^[A-Za-z0-9][A-Za-z0-9._-]*@D@ ]] || fail "Nome de comando inválido: @D@2"
        |}
        |
        |add_custom() {
        |  local kind="@D@1" package="@D@2" command="@D@3"
        |  check_custom "@D@package" "@D@command"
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
        |# ---- Vigia: pausa, espera pela Internet, retoma e apaga ----
        |
        |# Diz à app em que estado está a instalação, para mostrar os botões.
        |agent_state() { printf '\033]633;P;Agent=%s|%s\007' "@D@1" "@D@2"; }
        |notice() { printf '\n\033[1;38;5;221m%s\033[0m\n' "@D@1"; }
        |
        |# O curl passa pelo proxy, se houver um; antes de ele existir liga-se diretamente.
        |online() {
        |  local host
        |  for host in registry.npmjs.org www.google.com ports.ubuntu.com; do
        |    if command -v curl >/dev/null 2>&1; then
        |      curl -s -o /dev/null -m 8 "http://@D@host/" && return 0
        |    else
        |      timeout 8 bash -c ": </dev/tcp/@D@host/80" 2>/dev/null && return 0
        |    fi
        |  done
        |  return 1
        |}
        |
        |# Cortar o dpkg a meio pode estragar o Ubuntu: espera-se que acabe o pacote.
        |stop_worker() {
        |  local i
        |  for i in @D@(seq 120); do
        |    grep -qsx dpkg /proc/[0-9]*/comm || break
        |    [ "@D@i" -eq 1 ] && notice "A acabar o pacote atual…"
        |    sleep 1
        |  done
        |  kill -TERM -- "-@D@worker" 2>/dev/null
        |  for i in 1 2 3 4 5; do
        |    kill -0 -- "-@D@worker" 2>/dev/null || break
        |    sleep 1
        |  done
        |  kill -KILL -- "-@D@worker" 2>/dev/null
        |  wait "@D@worker" 2>/dev/null
        |}
        |
        |# Uma tecla em até um segundo; vazio se ninguém carregou.
        |read_key() {
        |  key=
        |  read -rsn1 -t 1 key
        |  [ "@D@?" -eq 1 ] && sleep 1
        |  key=@D@{key,,}
        |}
        |
        |wait_paused() {
        |  agent_state paused "@D@job"
        |  notice "Em pausa. [P] continuar · [X] apagar e reinstalar"
        |  while :; do
        |    read_key
        |    case "@D@key" in p|r) return ;; x) erase=1; return ;; esac
        |  done
        |}
        |
        |wait_online() {
        |  local tick=0
        |  agent_state offline "@D@job"
        |  notice "Sem Internet. Continua sozinho quando a ligação voltar. [R] tentar já · [X] apagar e reinstalar"
        |  while :; do
        |    read_key
        |    case "@D@key" in r) return ;; x) erase=1; return ;; p) wait_paused; return ;; esac
        |    tick=@D@((tick + 1))
        |    if [ @D@((tick % 4)) -eq 0 ] && online; then notice "A Internet voltou."; return; fi
        |  done
        |}
        |
        |# Corre a instalação noutro processo e fica a ouvir o teclado e a ligação.
        |supervise() {
        |  if [ ! -t 0 ] || [ ! -t 1 ]; then
        |    AMATCH_WORKER=1 bash "@D@0" "@D@@"
        |    return
        |  fi
        |  set +e
        |  job="@D@*"
        |  local code tick lost dropped next
        |  trap 'stop_worker; agent_state none "@D@job"; exit 130' INT TERM HUP
        |  while :; do
        |    agent_state running "@D@job"
        |    AMATCH_WORKER=1 setsid bash "@D@0" "@D@@" </dev/null &
        |    worker=@D@!
        |    tick=0 lost=0 dropped=0 erase=0 next=
        |    while kill -0 "@D@worker" 2>/dev/null; do
        |      read_key
        |      case "@D@key" in
        |        p) next=pause; break ;;
        |        r) next=again; break ;;
        |        x) next=erase; break ;;
        |      esac
        |      tick=@D@((tick + 1))
        |      [ @D@((tick % 10)) -eq 0 ] || continue
        |      if online; then lost=0; else lost=@D@((lost + 1)); dropped=1; fi
        |      if [ "@D@lost" -ge 3 ]; then next=offline; break; fi
        |    done
        |    if [ -n "@D@next" ]; then
        |      stop_worker
        |    else
        |      wait "@D@worker"; code=@D@?
        |      if [ "@D@code" -eq 0 ]; then agent_state none "@D@job"; return 0; fi
        |      if [ "@D@dropped" -eq 0 ] && online; then
        |        agent_state failed "@D@job"
        |        notice "A instalação parou com um erro. Podes recomeçar, ou apagar e reinstalar."
        |        return "@D@code"
        |      fi
        |      next=offline
        |    fi
        |    case "@D@next" in
        |      pause) wait_paused ;;
        |      offline) wait_online ;;
        |      erase) erase=1 ;;
        |    esac
        |    if [ "@D@erase" -eq 1 ]; then ( remove_agent "@D@{@:2}" ); fi
        |    notice "A continuar: o que já foi descarregado é aproveitado."
        |  done
        |}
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
        |    if [ -n "@D@{AMATCH_WORKER:-}" ]; then install_agent "@D@2"; else supervise "@D@1" "@D@2"; fi ;;
        |  add)
        |    if [ "@D@#" -ne 4 ]; then usage >&2; exit 64; fi
        |    if [ -n "@D@{AMATCH_WORKER:-}" ]; then add_custom "@D@2" "@D@3" "@D@4"; else supervise add "@D@2" "@D@3" "@D@4"; fi ;;
        |  remove|reinstall)
        |    if [ "@D@#" -ne 2 ] && [ "@D@#" -ne 4 ]; then usage >&2; exit 64; fi
        |    ( remove_agent "@D@{@:2}" )
        |    if [ "@D@1" = remove ]; then exit 0; fi
        |    if [ "@D@#" -eq 4 ]; then supervise add "@D@2" "@D@3" "@D@4"; else supervise install "@D@2"; fi ;;
        |  verify) verify_all ;;
        |  help|-h|--help) usage ;;
        |  *) usage >&2; exit 64 ;;
        |esac
        |
    """.trimMargin()
}
