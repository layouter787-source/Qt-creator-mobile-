package com.amatchstudio.code.ide

/**
 * Textos (shell e configuração) do ambiente Ubuntu. Sem dependências Android: os testes executam
 * estes scripts numa shell real, porque um erro de aspas aqui impede o terminal inteiro de abrir.
 *
 * Usa-se `@D@` no lugar do cifrão para nunca haver confusão com os templates do Kotlin.
 */
internal object UbuntuRuntimeScripts {
    const val LAUNCHER_MARKER = "# AMATCH_UBUNTU_ROOTFS_24_04"
    const val BASHRC_BEGIN = "# >>> AMATCH STUDIO CODE >>>"
    const val BASHRC_END = "# <<< AMATCH STUDIO CODE <<<"
    /** Abre o Codex com permissões que funcionam no PRoot. */
    const val CODEX_WRAPPER = "usr/local/lib/amatch/codex"

    const val GUEST_BRIDGE = "/var/lib/amatch/bridge"

    const val GUEST_PATH =
        "/root/.local/bin:/root/.opencode/bin:/root/.npm-global/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    /** Opções que só o proot do Termux tem. Vazias nos testes de host. */
    val ANDROID_PROOT_FLAGS = listOf("--link2symlink", "--sysvipc", "--kill-on-exit")

    data class Paths(
        val rootfs: String,
        val prefix: String,
        val proot: String,
        val projects: String,
        val temporary: String,
        /** Pasta por onde o comando `amatch` fala com a app. */
        val bridge: String,
        val shell: String = "/system/bin/sh",
    )

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun sh(text: String): String = text.trimIndent().replace("@D@", "$") + "\n"

    /** `ubuntu` abre a shell; `ubuntu comando args…` executa um programa do Ubuntu no diretório atual. */
    fun launcher(paths: Paths, prootFlags: List<String> = ANDROID_PROOT_FLAGS): String = sh(
        """
        #!${paths.shell}
        $LAUNCHER_MARKER
        ROOT=${shellQuote(paths.rootfs)}
        PREFIX=${shellQuote(paths.prefix)}
        PROOT=${shellQuote(paths.proot)}
        PROJECTS=${shellQuote(paths.projects)}
        PROOT_TMP_DIR=${shellQuote(paths.temporary)}
        BRIDGE=${shellQuote(paths.bridge)}
        FAKE="@D@ROOT/var/lib/amatch/proc"

        WORKSPACE="@D@{PWD:-/}"
        [ -d "@D@WORKSPACE" ] || WORKSPACE="@D@PROJECTS"
        # Cada projeto tem um caminho próprio e estável: os agentes guardam histórico e permissões por pasta.
        case "@D@WORKSPACE" in
          "@D@PROJECTS") GUEST_DIR=/projects ;;
          "@D@PROJECTS"/*) GUEST_DIR="/projects/@D@{WORKSPACE#"@D@PROJECTS"/}" ;;
          *) GUEST_DIR=/workspace ;;
        esac

        mkdir -p "@D@PROOT_TMP_DIR" "@D@PROJECTS" "@D@FAKE" "@D@BRIDGE"
        export PROOT_TMP_DIR
        unset LD_PRELOAD
        if [ -x "@D@PREFIX/libexec/proot/loader" ]; then
          PROOT_LOADER="@D@PREFIX/libexec/proot/loader"
          export PROOT_LOADER
        fi
        if [ -x "@D@PREFIX/libexec/proot/loader32" ]; then
          PROOT_LOADER_32="@D@PREFIX/libexec/proot/loader32"
          export PROOT_LOADER_32
        fi
        [ -d "@D@PREFIX/lib" ] && export LD_LIBRARY_PATH="@D@PREFIX/lib"

        # O PTY arranca a shell com "-i"; sem comando abre-se o Bash.
        [ "@D@{1:-}" = "-i" ] && shift
        [ "@D@#" -gt 0 ] || set -- /bin/bash --login

        if [ "@D@1" = codex ] && [ -x "@D@ROOT/$CODEX_WRAPPER" ]; then
          shift
          set -- "/$CODEX_WRAPPER" "@D@@"
        fi

        # O comando do utilizador fica no fim; as opções do proot são postas à frente dele.
        set -- -w "@D@GUEST_DIR" /usr/bin/env \
          -u LD_LIBRARY_PATH -u LD_PRELOAD -u PROOT_LOADER -u PROOT_LOADER_32 -u PROOT_TMP_DIR \
          -u JAVA_HOME -u ANDROID_ROOT -u ANDROID_DATA -u BOOTCLASSPATH -u PREFIX -u ENV \
          HOME=/root USER=root LOGNAME=root SHELL=/bin/bash TMPDIR=/tmp LANG=C.UTF-8 \
          TERM="@D@{TERM:-xterm-256color}" COLORTERM="@D@{COLORTERM:-truecolor}" \
          "TERM_PROGRAM=AMATCH STUDIO CODE" "AMATCH_WORKSPACE=@D@WORKSPACE" BROWSER=/usr/local/bin/xdg-open \
          HISTFILE=/root/.bash_history HISTSIZE=10000 HISTFILESIZE=20000 PIP_BREAK_SYSTEM_PACKAGES=1 \
          PATH=$GUEST_PATH "@D@@"

        # O Android esconde alguns ficheiros de /proc de que Node, Python e top precisam.
        for name in stat loadavg uptime version vmstat; do
          if ! cat "/proc/@D@name" >/dev/null 2>&1 && [ -f "@D@FAKE/@D@name" ]; then
            set -- -b "@D@FAKE/@D@name:/proc/@D@name" "@D@@"
          fi
        done
        [ -d /sys ] && set -- -b /sys "@D@@"
        [ -d /storage/emulated/0 ] && [ -r /storage/emulated/0 ] && set -- -b /storage/emulated/0:/sdcard "@D@@"

        exec "@D@PROOT" ${prootFlags.joinToString(" ") { shellQuote(it) }} -0 -r "@D@ROOT" \
          -b /dev -b /proc -b /proc/self/fd:/dev/fd -b "@D@ROOT/tmp:/dev/shm" \
          -b "@D@BRIDGE:$GUEST_BRIDGE" -b "@D@PROJECTS:/projects" -b "@D@WORKSPACE:/workspace" "@D@@"
        """,
    )

    /** Valores plausíveis para os ficheiros de /proc bloqueados pelo Android. */
    fun fakeProcFiles(cpuCount: Int): Map<String, String> {
        val count = cpuCount.coerceIn(1, 64)
        val line = "1000 0 1000 100000 0 0 0 0 0 0"
        return mapOf(
            "stat" to buildString {
                append("cpu  ").append(line).append('\n')
                repeat(count) { append("cpu").append(it).append(' ').append(line).append('\n') }
                append("intr 0\nctxt 0\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n")
            },
            "loadavg" to "0.10 0.10 0.10 1/100 1\n",
            "uptime" to "10000.00 10000.00\n",
            "version" to "Linux version 6.1.0-amatch (android) #1 SMP PREEMPT\n",
            "vmstat" to "nr_free_pages 100000\npgpgin 0\npgpgout 0\npswpin 0\npswpout 0\n",
        )
    }

    /** Um Ubuntu novo não traz as listas de pacotes: sem isto o primeiro `apt install` diria que nada existe. */
    private fun aptWrapper(name: String): String = sh(
        """
        #!/bin/sh
        for argument in "@D@@"; do
          case "@D@argument" in
            -*) continue ;;
            install)
              ls /var/lib/apt/lists/*_Packages* >/dev/null 2>&1 || /usr/bin/apt-get update || exit
              # Sem certificados, git, curl e pip recusariam qualquer ligação https.
              [ -e /etc/ssl/certs/ca-certificates.crt ] || set -- "@D@@" ca-certificates ;;
          esac
          break
        done
        exec /usr/bin/$name "@D@@"
        """,
    )

    /** Ficheiros de configuração do rootfs, relativos à raiz. True = executável. */
    fun systemFiles(): Map<String, Pair<String, Boolean>> = mapOf(
        "usr/sbin/policy-rc.d" to (sh(
            """
            #!/bin/sh
            # Sem systemd dentro do Android: os pacotes não devem tentar arrancar serviços.
            exit 101
            """,
        ) to true),
        "etc/apt/apt.conf.d/99amatch" to (
            "APT::Sandbox::User \"root\";\n" +
                "APT::Install-Recommends \"false\";\n" +
                "Acquire::Retries \"3\";\n" +
                "Dpkg::Options { \"--force-confdef\"; \"--force-confold\"; };\n" to false
            ),
        // Pede à app para abrir a ligação no navegador do telemóvel (login dos agentes).
        "usr/local/bin/xdg-open" to (sh(
            """
            #!/bin/sh
            case "@D@1" in
              http://*|https://*)
                if ! { printf '\033]7770;open;%s\007' "@D@1" >/dev/tty; } 2>/dev/null; then
                  printf '%s\n' "@D@1"
                fi ;;
              *) echo "xdg-open: só são suportadas ligações http(s)" >&2; exit 2 ;;
            esac
            """,
        ) to true),
        "usr/local/bin/amatch" to (AgentBridge.script(GUEST_BRIDGE, "/bin/sh") to true),
        // No PRoot já se é root: o sudo dos tutoriais só precisa de correr o comando.
        "usr/local/bin/sudo" to (sh(
            """
            #!/bin/sh
            while [ @D@# -gt 0 ]; do
              case "@D@1" in
                -u|-g|-p|-h|-C|--user|--group|--prompt|--host) shift; [ @D@# -gt 0 ] && shift ;;
                --) shift; break ;;
                -i|-s|--login|--shell) shift; [ @D@# -gt 0 ] || set -- /bin/bash -l ;;
                -v|-k|-K|--validate|--reset-timestamp) exit 0 ;;
                -*) shift ;;
                *) break ;;
              esac
            done
            [ @D@# -gt 0 ] || { echo "uso: sudo comando [argumentos]" >&2; exit 1; }
            exec /usr/bin/env "@D@@"
            """,
        ) to true),
        "$CODEX_WRAPPER" to (sh(
            """
            #!/bin/sh
            # O Codex fecha cada comando num bubblewrap, que o Android não permite: nada corria nem se gravava.
            # Aqui abre sem ele e, em troca, trata a pasta como não confiável: pergunta antes de cada comando
            # e de cada alteração. Quem escolher as suas permissões (opções ou config.toml) fica com elas.
            for argument in "@D@@"; do
              case "@D@argument" in
                exec|e|review|-h|--help|-V|--version|-C*|--cd*|-s*|--sandbox*|-a*|--ask-for-approval*|-c*|--config*|-p*|--profile*|--full-auto|--yolo|--dangerously*|--remote*)
                  exec codex "@D@@" ;;
                agents|login|logout|mcp|mcp-server|plugin|app-server|remote-control|completion|update|doctor|sandbox|debug|apply|cloud|queue|archive|unarchive|delete|migrate-*|exec-server|features|help)
                  exec codex "@D@@" ;;
              esac
            done
            FOLDER=@D@(pwd -P)
            case "@D@FOLDER" in *[\"\\]*) exec codex "@D@@" ;; esac
            if grep -qE '^[[:space:]]*(sandbox_mode|default_permissions|approval_policy)[[:space:]]*=' "@D@{CODEX_HOME:-@D@HOME/.codex}/config.toml" 2>/dev/null; then
              exec codex "@D@@"
            fi
            exec codex -C "@D@FOLDER" -c 'sandbox_mode="danger-full-access"' \
              -c "projects={\"@D@FOLDER\"={trust_level=\"untrusted\"}}" "@D@@"
            """,
        ) to true),
        "usr/local/bin/apt" to (aptWrapper("apt") to true),
        "usr/local/bin/apt-get" to (aptWrapper("apt-get") to true),
        "etc/hostname" to ("amatch\n" to false),
        "etc/hosts" to ("127.0.0.1 localhost amatch\n::1 localhost ip6-localhost ip6-loopback\n" to false),
        "root/.hushlogin" to ("" to false),
    )

    /** Bloco gerido pela app dentro do .bashrc; o resto do ficheiro é do utilizador. */
    fun bashrcBlock(): String = sh(
        """
        $BASHRC_BEGIN
        if [[ @D@- == *i* ]]; then
          export PS1='\[\e[1;38;5;79m\]amatch\[\e[0m\] \[\e[1;34m\]\w\[\e[0m\] \[\e[38;5;245m\]❯\[\e[0m\] '
          alias ls='ls --color=auto' ll='ls -alF --color=auto' grep='grep --color=auto'
          command -v less >/dev/null 2>&1 || export PAGER=cat
          shopt -s checkwinsize histappend
          codex() { "/$CODEX_WRAPPER" "@D@@"; }
          command_not_found_handle() {
            printf '%s: comando não encontrado. Para o instalar: apt install %s (ou procura com: apt search %s)\n' "@D@1" "@D@1" "@D@1" >&2
            return 127
          }
          if [[ "@D@{TERM_PROGRAM:-}" == "AMATCH STUDIO CODE" && -z "@D@{__amatch_active:-}" ]]; then
            __amatch_active=1
            __amatch_ready=0
            __amatch_prompt() {
              local status=@D@?
              printf '\e]633;D;%s\a\e]633;A\a\e]633;P;Cwd=%s\a' "@D@status" "@D@PWD"
              __amatch_ready=1
              return "@D@status"
            }
            __amatch_preexec() {
              [[ "@D@__amatch_ready" == 1 && "@D@BASH_COMMAND" != __amatch_prompt* ]] || return 0
              __amatch_ready=0
              printf '\e]633;C\a'
            }
            PROMPT_COMMAND="__amatch_prompt@D@{PROMPT_COMMAND:+;@D@PROMPT_COMMAND}"
            trap '__amatch_preexec' DEBUG
          fi
        fi
        $BASHRC_END
        """,
    )

    /** Coloca ou atualiza o bloco da app sem tocar no que o utilizador escreveu. */
    fun mergeBashrc(existing: String): String {
        val withoutOld = listOf(
            BASHRC_BEGIN to BASHRC_END,
            "# >>> AMATCH STUDIO CODE SHELL INTEGRATION >>>" to "# <<< AMATCH STUDIO CODE SHELL INTEGRATION <<<",
        ).fold(existing) { text, (begin, end) ->
            val from = text.indexOf(begin)
            val to = if (from < 0) -1 else text.indexOf(end, from)
            if (to < 0) text else text.removeRange(from, to + end.length)
        }.trim()
        return (if (withoutOld.isEmpty()) "" else withoutOld + "\n\n") + bashrcBlock()
    }

    fun forwarder(command: String, launcher: String, shell: String = "/system/bin/sh"): String = sh(
        """
        #!$shell
        # AMATCH_UBUNTU_COMMAND:$command
        exec ${shellQuote(launcher)} ${shellQuote(command)} "@D@@"
        """,
    )
}
