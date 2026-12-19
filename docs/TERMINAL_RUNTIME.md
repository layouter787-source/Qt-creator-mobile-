# Terminal runtime — AMATCH STUDIO CODE

## Arquitetura

O Terminal é composto por três camadas independentes:

1. **PTY nativo (amatch_pty)** — cria uma pseudo-terminal no Android, inicia /system/bin/sh -i com diretório e ambiente controlados, encaminha entrada/saída, redimensionamento e sinais do processo.
2. **Emulador VT/ANSI** — org.connectbot:termlib:0.0.36 interpreta sequências ANSI/VT, cores, cursor, scrollback, seleção e entrada IME.
3. **Interface Compose** — apresenta sessões, separadores, estado do shell e teclas rápidas para uso em ecrã tátil.

O PTY não é um emulador de shell: é o canal de terminal real para um processo Android. O ConnectBot termlib não cria processos; recebe os bytes do PTY e devolve os bytes de teclado ao PTY.

## Sessões

- Cada workspace tem um conjunto de sessões independente.
- Até seis sessões PTY podem estar abertas por workspace.
- As sessões são mantidas num registo ao nível do processo da aplicação. Navegar para outra secção e voltar ao Terminal não encerra a shell.
- Fechar uma sessão envia HUP e, se necessário, TERM/KILL ao grupo de processos, aguarda e fecha o descritor PTY.
- A sessão guarda o diretório de trabalho inicial, o estado e o código de saída.
- O histórico do shell é encaminhado para HOME/.sh_history, quando suportado pela shell.
- Ao encerrar ou o sistema terminar o processo da aplicação, uma shell em execução não pode ser retomada como se o processo ainda estivesse vivo. O histórico em disco continua sujeito às regras da shell.

## Ambiente do shell

O processo recebe HOME, TMPDIR, PWD, PATH, TERM=xterm-256color, COLORTERM=truecolor, SHELL=/system/bin/sh, HISTFILE e, quando encontrados, JAVA_HOME e LD_LIBRARY_PATH.

O PATH inclui as toolchains privadas do amatch (C/C++, JDK, Kotlin e packaging), files/agents/bin e diretórios de sistema disponíveis. Um executável só funciona quando está realmente instalado e é compatível com Android/ABI.

O processo corre com o UID e as permissões da aplicação. Não usa root, não ultrapassa o sandbox Android e não dá acesso automático à pasta privada de outras aplicações, incluindo Termux.

## Controlos móveis

O emulador recebe o teclado físico e o IME Android. A barra rápida fornece ESC, TAB, Ctrl+C, Ctrl+D, Ctrl+L e setas. O botão de interrupção envia o carácter VINTR através da PTY, permitindo que a disciplina do terminal sinalize o grupo de processos em foreground.

O terminal usa a geometria informada pelo emulador e encaminha alterações de dimensão para TIOCSWINSZ/SIGWINCH.

## Agentes externos

A TUI de agentes permanece separada do shell:
- Codex CLI, Claude Code e Antigravity são executáveis externos distintos;
- a seleção automática só considera CLIs detetados e com autenticação confirmada;
- o gestor visual e o comando `agent-setup` instalam e verificam individualmente Codex, Claude Code, OpenCode, Qwen Code, Meta Muse Code, Antigravity, Kimi Code, GitHub Copilot CLI, MiniMax Code, Kiro, Goose, Aider e Gemini CLI legado/transição;
- o orquestrador local do amatch não precisa de OpenRouter, 9Router ou uma chave de routing adicional;
- a TUI de agentes pode usar os modos headless oficiais, mas a interface nativa interativa de cada fornecedor ainda precisa de transporte/protocolo próprio (PTY, ACP ou App Server).

O facto de existir PTY não significa que esses CLIs estejam instalados ou sejam compatíveis com Android. O perfil Ubuntu usa uma raiz Linux de userland PRoot; não fornece kernel Ubuntu, root real nem os recursos de kernel exigidos por todos os sandboxes. Cada CLI precisa de validação própria no aparelho.

## Dependências e licenças

- ConnectBot termlib 0.0.36 — Apache License 2.0: https://github.com/connectbot/termlib/tree/0.0.36
- libvterm incluída pelo termlib — licença MIT: https://github.com/neovim/libvterm

A aplicação mantém a dependência publicada como biblioteca e não copia nem modifica o código-fonte da biblioteca. As respetivas licenças e avisos devem acompanhar as distribuições do amatch.

## Build Android

O build requer:
- Android SDK Platform 36 e Build Tools 36.0.0;
- Android NDK 27.0.12077973;
- CMake 3.22.1;
- Gradle 8.13;
- Android Gradle Plugin 8.13.2;
- Kotlin 2.3.0.

O CMake compila app/src/main/cpp/terminal_pty.cpp para libamatch_pty.so nas ABIs configuradas no app/build.gradle.kts.

## Testes manuais obrigatórios em dispositivo

Depois de um APK compilar e instalar, validar pelo menos:

1. Abrir Terminal global, executar pwd e verificar que a pasta inicial é o diretório de projetos.
2. Executar cd e depois pwd; o diretório deve continuar alterado no comando seguinte.
3. Definir export amatch_TEST=ok e executar echo $amatch_TEST num comando seguinte.
4. Executar clear, usar setas no histórico e confirmar que scrollback e cores continuam a funcionar.
5. Executar um processo longo e interrompê-lo com Ctrl+C.
6. Abrir duas sessões, alternar entre elas e confirmar que cada sessão mantém diretório e variáveis independentes.
7. Abrir um projeto e validar que o Terminal contextual usa a raiz desse projeto.
8. Navegar para outra secção do app, regressar e confirmar que a sessão continua ativa.
9. Fechar uma sessão e confirmar que os descritores/processos são libertados.
10. Repetir em cada ABI/dispositivo oficialmente suportado.

A aprovação do CI demonstra compilação e testes automatizados; não substitui esta validação de PTY, teclado e ciclo de vida num dispositivo Android real.


## Perfil Linux Ubuntu e shell de desenvolvimento

O perfil principal usa Ubuntu Base 24.04.5 ARM64 como userland privado, iniciado dentro de um PTY Android por PRoot. O Bash é a shell interativa. A pasta de projeto é montada em `/workspace`, o HOME da distribuição fica em `/root`, e as ferramentas instaladas com APT/NPM/Python permanecem na raiz Ubuntu da aplicação.

O perfil Android Shell (`/system/bin/sh`) continua disponível como alternativa. O terminal escolhe Ubuntu como sessão inicial quando a distribuição já está instalada; numa instalação nova, a interface solicita que o utilizador instale a raiz Ubuntu antes de abrir a shell principal.

A raiz é obtida do repositório oficial Ubuntu Base, com SHA-256 verificado antes da extração. O instalador impõe limites para tamanho comprimido, tamanho extraído e número de entradas TAR, valida a raiz em staging e só depois a ativa. A pasta de trabalho é montada como `/workspace`. O instalador também atualiza o comando `agent-setup` quando a distribuição já existe, sem substituir os pacotes ou a HOME do utilizador.

### Limites do ambiente Android

Isto é uma distribuição Linux de userland executada sobre o kernel Android — não é uma máquina virtual com kernel Ubuntu nem um ambiente root real. PRoot não fornece systemd, módulos de kernel, namespaces, cgroups, mounts reais, FUSE ou iptables. O gestor de pacotes não deve iniciar automaticamente daemons de sistema; o rootfs contém `policy-rc.d` para impedir esse comportamento. Os serviços que forem compatíveis podem ser iniciados manualmente.

Não é correto prometer Docker daemon, systemd ou compatibilidade universal com qualquer CLI. Algumas ferramentas dependem de funcionalidades do kernel ou sandbox que não estão disponíveis num Android sem root. A execução de operações intensivas em ficheiros também pode ser mais lenta sob PRoot.

### Integração de shell

O Bash recebe marcadores OSC 633 de início/fim de prompt, pré-execução, conclusão de comando, código de saída e diretório atual. O parser observa apenas metadados, limita o tamanho das sequências e encaminha os bytes originais sem os modificar. Os metadados nunca executam comandos nem abrem URLs. A integração é idempotente quando `.bashrc` é carregado mais de uma vez.

### Catálogo e comando de agentes

O catálogo visual inclui os agentes oficiais listados em `AGENT_CLI_CATALOG.md`. O comando `agent-setup` disponibiliza listagem, instalação base, Node.js 22, instalação/atualização individual e verificação de todas as versões detetadas.

A instalação apenas confirma que o instalador terminou e que `--version` respondeu. Compatibilidade real, autenticação e execução de tarefas exigem teste no dispositivo.

### Validação ainda necessária

- CI compilar o projeto, executar os testes Kotlin/C++ e validar os artefactos.
- Emulador Android testar PTY/JNI, arranque do launcher, shell interativa, `pwd`, `cd`, resize, Ctrl+C, Unicode e encerramento.
- Dispositivo Android ARM64 confirmar PRoot, Gboard/teclado físico, espaço livre, instalação APT e execução real de cada CLI.
- Um agente só é considerado compatível depois de a instalação e o comando de versão serem executados no dispositivo; o sucesso do instalador, isoladamente, não prova que o agente funcione.
