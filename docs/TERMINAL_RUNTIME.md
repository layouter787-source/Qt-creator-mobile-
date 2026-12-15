# Terminal runtime — AMATCH STUDIO CODE

## Arquitetura

O Terminal é composto por três camadas independentes:

1. **PTY nativo (amatch_pty)** — cria uma pseudo-terminal no Android, inicia /system/bin/sh -i com diretório e ambiente controlados, encaminha entrada/saída, redimensionamento e sinais do processo.
2. **Emulador VT/ANSI** — org.connectbot:termlib:0.0.16 interpreta sequências ANSI/VT, cores, cursor, scrollback, seleção e entrada IME.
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
- o orquestrador local do amatch não precisa de OpenRouter, 9Router ou uma chave de routing adicional;
- a TUI de agentes pode usar os modos headless oficiais, mas a interface nativa interativa de cada fornecedor ainda precisa de transporte/protocolo próprio (PTY, ACP ou App Server).

O facto de existir PTY não significa que esses CLIs estejam instalados ou sejam compatíveis com Android. CLIs que exigem um ambiente Linux completo podem precisar de um worker remoto; esse backend não faz parte desta implementação local.

## Dependências e licenças

- ConnectBot termlib 0.0.16 — Apache License 2.0: https://github.com/connectbot/termlib/tree/0.0.16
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
