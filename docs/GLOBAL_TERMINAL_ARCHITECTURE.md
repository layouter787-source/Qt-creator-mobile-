# Arquitetura do Terminal Global — AMATCH STUDIO CODE

Estado: especificação atualizada com a primeira implementação PTY/VT. A compilação CI e os testes em dispositivos ainda têm de ser confirmados.

## 1. Objetivo

Implementação atual e passos de validação: [TERMINAL_RUNTIME.md](TERMINAL_RUNTIME.md). O documento abaixo mantém os requisitos completos; não significa que cada aplicação de terminal já tenha passado nos testes de aceitação.

O terminal deve ser uma ferramenta de desenvolvimento Android integrada à IDE, e não apenas uma caixa de texto que executa comandos isolados.

Requisitos fundamentais:

- Funcionar sem nenhum projeto aberto.
- Abrir por uma das três áreas principais: Projetos, Terminal e Configurações.
- Ter sessões de shell reais, interativas e persistentes enquanto a sessão estiver viva.
- Permitir múltiplos terminais independentes, cada um com diretório, ambiente, histórico e processos próprios.
- Executar ferramentas e compiladores instalados dentro do espaço privado da aplicação.
- Abrir e trabalhar em projetos existentes, criar novos projetos e pedir à IDE operações como build.
- Continuar disponível ao mudar entre a aba Terminal e o editor, sem matar o processo da sessão.
- Não exigir root nem escapar do sandbox Android; disponibilizar um userland Ubuntu PRoot para instalar e testar CLIs de agentes individualmente.

O terminal disponibiliza Ubuntu Base 24.04.5 ARM64 como distribuição Linux de userland sobre o kernel Android, dentro do sandbox da aplicação. Não é um kernel Ubuntu, não concede root real e não fornece systemd, namespaces, cgroups, módulos de kernel, FUSE, iptables nem mounts reais.

## 2. Navegação e experiência

### Navegação principal

A navegação exterior mantém exatamente três destinos:

1. **Projetos** — lista, criação, importação e abertura de projetos.
2. **Terminal** — terminal global, independente de projeto aberto.
3. **Configurações** — aparência, editor, toolchains, provedores e restantes preferências.

O antigo destino principal «Build logs» deixa de ocupar uma aba. O build continua disponível dentro do workspace do projeto e também poderá ser solicitado a partir do terminal por um comando integrado da IDE.

### Entrada no Terminal

Ao entrar pela primeira vez:

- Criar uma sessão chamada «Terminal 1».
- Diretório inicial: pasta privada `files/projects`, onde a IDE guarda os projetos.
- Shell inicial: `/system/bin/sh` do Android, em modo interativo.
- Mostrar o diretório atual, o nome da sessão e o estado do processo.
- Abrir o teclado apenas quando o utilizador tocar na área de entrada.

A pasta `Projects` é o diretório de trabalho inicial, não um jail de segurança. O limite real de acesso continua a ser o sandbox Android. Acesso a documentos fora do espaço privado deve ser feito por importação/exportação explícita através do Storage Access Framework.

### Organização visual proposta

- Cabeçalho: nome da sessão, diretório atual e estado do processo.
- Faixa de sessões: abas independentes e botão «+» para nova sessão.
- Área central: terminal real com cursor, cores ANSI, seleção, copiar, colar e scrollback.
- Barra de teclas: Esc, Tab, Ctrl, Alt, setas, Home, End, PgUp, PgDn e combinações úteis.
- Teclado Android: entrada direta para o terminal, sem obrigar a escrever comandos numa caixa que só envia após Enter.
- Menu de sessão: renomear, limpar ecrã, procurar no histórico, fechar sessão e terminar processo.
- Atalhos de projeto: escolher a pasta de um projeto e abrir esse projeto no editor.

Em telemóveis, a faixa de sessões pode rolar horizontalmente. Em ecrãs largos, poderá ocupar uma coluna lateral ou permitir dividir o terminal em painéis numa fase posterior.

## 3. Modelo de sessão

Cada sessão será independente. O modelo mínimo deve guardar:

| Campo | Significado |
| --- | --- |
| `id` | Identificador estável da sessão |
| `title` | Nome mostrado na aba |
| `workingDirectory` | Diretório de trabalho atual |
| `projectId` | Projeto associado, quando existir |
| `pid` | Processo shell principal |
| `ptyMasterFd` | Canal PTY mantido pelo motor nativo |
| `rows / columns` | Dimensões atuais do terminal |
| `environment` | Variáveis de ambiente da sessão |
| `exitStatus` | Resultado quando o shell termina |
| `scrollback` | Histórico visual limitado |
| `createdAt` | Momento de criação |

Comportamento:

- `cd`, `export`, aliases e variáveis persistem na mesma sessão porque os comandos são executados no mesmo shell.
- Uma nova aba cria outro shell, com ambiente e diretório independentes.
- Fechar uma sessão pergunta antes de terminar processos ainda ativos.
- Trocar de aba, abrir o editor ou rodar uma compilação não deve destruir as outras sessões.
- A sessão não pode prometer sobreviver à terminação do processo da aplicação pelo Android. Após reiniciar a aplicação, a IDE pode restaurar a lista de sessões e o scrollback guardado, mas um processo shell antigo não pode ser ressuscitado; deve ser mostrado como encerrado.

## 4. Motor de terminal: camadas

A implementação deve separar quatro responsabilidades:

```text
GlobalTerminalScreen (Jetpack Compose)
           |
TerminalSessionManager
           |
    TerminalSession
      /         \
PTY / JNI     Terminal Emulator
      \         /
       Shell + Processos
           |
   Android app sandbox
```

### 4.1. PTY e processos

A primeira ponte JNI/C++ do amatch está implementada em:

- `TerminalPtyBridge.java`;
- `app/src/main/cpp/terminal_pty.cpp`;
- `app/src/main/cpp/CMakeLists.txt`.

Ela cria o master PTY com `posix_openpt`, `grantpt`, `unlockpt`, abre o slave, cria o processo filho, configura uma nova sessão/controlling terminal, liga stdin/stdout/stderr ao slave e executa `/system/bin/sh -i`. O lado Kotlin lê e escreve bytes, atualiza dimensões e pode fechar a sessão com sinais.

Esta implementação usa a sequência explícita PTY + fork + setsid + TIOCSCTTY + execve; não usa a função `forkpty`. O processo usa as permissões normais da aplicação. O comportamento de PTY e fork precisa ser validado nas versões/dispositivos Android suportados.

### 4.2. Emulador VT/ANSI

A escolha inicial é **ConnectBot termlib 0.0.36**, adicionado como dependência Android. O componente Compose `Terminal` recebe o emulador criado por `TerminalEmulatorFactory`; os bytes de teclado seguem pelo callback para o PTY e a saída do PTY alimenta o emulador. Esta versão também encaminha texto de teclados Android que chega como `ACTION_MULTIPLE`.

A biblioteca fornece interpretação VT/ANSI, scrollback, cursor, seleção, cores e integração com o IME. A versão e os limites estão documentados em [TERMINAL_RUNTIME.md](TERMINAL_RUNTIME.md).

A implementação ainda não deve anunciar compatibilidade universal com `vim`, `less`, `htop`, `nano` ou `tmux`. Esses programas dependem de estarem instalados, de modos de terminal específicos e de testes reais em Android. A TUI do fornecedor de agentes também não está incorporada automaticamente no emulador.

### 4.3. Ponte nativa

Interface JNI atualmente implementada:

- `spawn(workingDirectory, environment, rows, columns)`
- `read(handle, buffer, timeoutMillis)`
- `write(handle, bytes, offset, length)`
- `resize(handle, rows, columns)`
- `sendSignal(handle, signal)`
- `waitForExit(handle, timeoutMillis)`
- `close(handle)`

A leitura e escrita são feitas fora da thread principal. As operações no descritor são sincronizadas para impedir que uma sessão seja fechada enquanto uma leitura está ativa. A saída é enviada ao emulador em blocos; o teclado é colocado numa fila ordenada e encaminhado para o PTY.

### 4.4. Gestão de sessões

`TerminalSessionRegistry` é o dono das sessões enquanto o processo da app estiver vivo. A UI apenas subscreve os estados e envia eventos de teclado. A primeira versão permite até seis sessões por workspace e mantém-nas em memória durante a navegação entre ecrãs.

- A navegação não cria nem destrói shells por acidente.
- O emulador reporta mudanças de dimensão e estas são encaminhadas para o PTY.
- O scrollback é mantido pelo emulador VT, com limites internos da biblioteca.
- Quando o processo terminar, a sessão mostra o código de saída e permite criar outra.
- O estado de um processo shell vivo não sobrevive ao encerramento forçado do processo da aplicação.

## 5. Ambiente e toolchains

Cada sessão recebe um ambiente controlado e documentado:

- `HOME`: diretório privado do utilizador dentro da app.
- `TMPDIR`: cache temporária da app.
- `PATH`: utilitários do Android e toolchains realmente instaladas.
- `JAVA_HOME`: apenas quando o JDK estiver instalado e validado.
- `TERM` e `COLORTERM`: valores coerentes com o emulador escolhido.

A app já tem diretórios de toolchains privados para C/C++, Java, Kotlin e ferramentas de packaging. O terminal deve descobrir ferramentas existentes, verificar se são executáveis e só as anunciar quando estiverem disponíveis. Não deve assumir que Node.js ou Python estão instalados só por aparecerem no PATH.

### Gestor de runtimes

Uma fase própria terá de gerir runtimes opcionais:

- Nome, versão, ABI e origem de cada pacote.
- Compatibilidade com Android/Bionic, não apenas com Linux ARM64/glibc.
- Espaço em disco, versão instalada, atualização e remoção.
- Download com checksum e assinatura verificável quando disponível.
- Instalação atómica, validação de binários e rollback em caso de falha.
- PATH atualizado apenas para runtimes instalados e compatíveis.

Node.js, Python e outros runtimes de programação podem ser avaliados nesta camada. Esta especificação não autoriza nem inicia instalação automática de agentes ou CLIs de IA.

## 6. Integração com a IDE

O terminal e a IDE devem partilhar serviços, não tentar controlar um ao outro através de cliques na UI.

### Diretórios e projetos

- A raiz global é `files/projects`.
- A sessão inicial começa nessa raiz.
- O utilizador pode selecionar um projeto para mudar o diretório da sessão.
- Se o terminal criar/alterar ficheiros, o índice e a árvore da IDE devem ser atualizados.
- Se um ficheiro estiver aberto e for alterado externamente, a IDE deve detetar a alteração e avisar antes de sobrescrever conteúdo não guardado.

### Comandos integrados amatch

Disponibilizar uma interface CLI própria, por exemplo:

- `qtc project list`
- `qtc project create <nome> --template kotlin`
- `qtc project open <nome>`
- `qtc build debug`
- `qtc build release`
- `qtc logs build`

Estes comandos devem chamar serviços internos tipados da IDE por um canal local autenticado à própria app, e não montar comandos shell com texto não confiável. O motor de build será o mesmo usado pelo botão Build do editor, incluindo os mesmos logs e estados.

Os argumentos de caminhos têm de ser validados e normalizados. O comando `qtc project create` usa os modelos existentes e atualiza a biblioteca de projetos. `qtc build` só pode atuar num projeto selecionado/aberto e nunca instalar automaticamente um APK.

### Agentes de programação externos

O Terminal terá uma TUI própria para selecionar e controlar agentes oficiais externos (Codex CLI, Claude Code e Antigravity CLI). Estes agentes não são o mesmo que o agente do Chat/API: cada um mantém o seu motor, autenticação, modelo, políticas e sessões.

A integração inicial e os limites de compatibilidade Android estão descritos em [AGENT_INTEGRATION_ARCHITECTURE.md](AGENT_INTEGRATION_ARCHITECTURE.md). O Chat API e a TUI externa partilham um registo neutro de continuidade por workspace, sem tentar fundir a memória privada dos fornecedores.

O Terminal integra o PTY e o emulador VT/ANSI existentes. O seletor Agentes abre a TUI original de cada fornecedor numa sessão PTY independente quando o CLI está disponível e autenticado; a compatibilidade de cada versão/ABI ainda depende de validação no dispositivo.

## 7. Segurança e limites

- Executar sempre como utilizador normal da aplicação; sem root, escalada de privilégios ou bypass do sandbox.
- Não expor passwords, tokens, keystores ou ficheiros de assinatura ao contexto do agente.
- Acesso a ficheiros do projeto deve usar caminhos canónicos e impedir travessia de diretórios quando uma operação estiver limitada a um projeto.
- Não executar conteúdo vindo da rede sem ação explícita do utilizador.
- Não permitir que sequências OSC/ANSI recebidas do processo copiem dados da área de transferência ou abram URLs silenciosamente.
- Limitar scrollback, saída de processos e memória por sessão.
- Encerrar processos e libertar descritores corretamente.
- Mostrar claramente quando uma ferramenta está indisponível ou quando o Android terminou uma sessão.

## 8. Testes de aceitação

Antes de chamar o terminal de completo, testar:

1. `pwd`, `echo`, `cd` e `export` na mesma sessão; confirmar que diretório e variáveis persistem.
2. Abrir duas sessões e confirmar que os seus diretórios e ambientes não se misturam.
3. Correr um programa que produz saída sem newline e atualiza a mesma linha (progresso).
4. Cores ANSI, cursor, limpar ecrã, scrollback e pesquisa.
5. Redimensionar o ecrã com teclado aberto, rotação e janela larga; confirmar o tamanho visto por `stty size`.
6. Ctrl+C, Ctrl+D, processo terminado e fecho da sessão; confirmar ausência de processos órfãos.
7. Gboard, acentos, composição IME, copiar/colar, Tab, setas, Ctrl e teclado físico.
8. Unicode, emojis, caracteres de largura dupla e texto longo.
9. Testar programas interativos compatíveis com a biblioteca escolhida.
10. Criar um projeto com `qtc project create`, confirmar que aparece em Projetos, abrir no editor e compilar com `qtc build debug`.
11. Executar testes no minSdk 26 e numa versão Android recente.
12. Confirmar que mudar entre Projetos, Terminal, Configurações e editor não destrói sessões.

## 9. Fases de implementação

**Fase 0 — protótipo técnico**
- Comparar os emuladores candidatos.
- Testar PTY + shell interativo num ecrã de teste.
- Validar minSdk 26, Gboard, resize, processos e licenças.
- Decidir a biblioteca de emulação antes de mexer na UI definitiva.

**Fase 1 — PTY real**
- JNI/C++ com `forkpty`, I/O contínuo, sinais, resize e limpeza de processos.
- Uma sessão persistente e shell Android interativo.
- Testes automatizados do ciclo de vida.

**Fase 2 — emulação e entrada**
- Integrar o emulador selecionado.
- ANSI/VT, scrollback, Unicode, IME, teclas de controlo, copiar/colar e teclado físico.

**Fase 3 — sessões e navegação**
- Múltiplas abas, sessões independentes, estado preservado ao navegar.
- Ecrã global e terminal contextual dentro do projeto usando o mesmo motor.

**Fase 4 — integração com IDE**
- Comandos `qtc` para projetos, build e logs.
- Sincronização de ficheiros e atualização da árvore.
- Gestor de runtimes e validação de ferramentas instaladas.

**Fase 5 — robustez e acabamento**
- Testes de carga, memória, acessibilidade, segurança, erros de processo e dispositivos diferentes.
- Só depois declarar suporte a ferramentas interativas específicas.

## 10. Critério de conclusão

O terminal só será considerado completo quando tiver PTY real, shell persistente, emulador VT/ANSI, sessões múltiplas, teclado/IME funcional, resize, sinais/processos corretos e integração verificada com os projetos e o motor de build da IDE.

Uma caixa de comandos com saída de texto, mesmo que tenha cores e histórico, não cumpre este critério.


## 11. Ubuntu userland e agente CLI

O perfil principal do Terminal usa Ubuntu Base 24.04.5 ARM64, Bash e APT dentro de uma raiz privada. A raiz é iniciada por PRoot sobre o kernel Android; o projeto é montado em `/workspace`. Android Shell continua disponível como perfil alternativo.

O instalador valida SHA-256, limita a extração, usa uma pasta de staging e atualiza scripts auxiliares sem remover a HOME ou pacotes do utilizador. O rootfs inclui uma política `policy-rc.d` para impedir que os pacotes tentem iniciar serviços automaticamente num ambiente sem systemd.

O catálogo de agentes CLI inclui Codex, Claude Code, OpenCode, Qwen Code, Meta Muse Code, Antigravity CLI, Kimi Code, GitHub Copilot CLI, MiniMax Code, Kiro CLI, Goose, Aider e Gemini CLI (legado/transição). Os instaladores são comandos oficiais dos fornecedores e são executados individualmente, depois de confirmação. O comando `agent-setup` existe dentro do Ubuntu e oferece `list`, `base`, `node`, `install <id>`, `update <id>` e `verify`.

A compatibilidade é verificada em três níveis: instalação, execução de `--version`, e teste real/autenticação no dispositivo. Os níveis não devem ser confundidos.

## 12. Limites de kernel

PRoot não implementa um kernel Linux, root verdadeiro, systemd, namespaces, cgroups, FUSE, iptables, mounts reais ou Docker daemon. Qualquer agente que exija sandbox de kernel pode falhar. O terminal deve mostrar essa limitação e não deve declarar suporte universal a todos os CLIs. A execução pode ser mais lenta que num sistema Linux nativo devido à tradução de acessos a ficheiros.

## 13. Testes de aceitação

1. Compilação Kotlin e testes unitários de parser OSC, catálogo de agentes e script `agent-setup`.
2. Testes C++ PTY de transporte, concorrência, backpressure, resize e encerramento.
3. Testes instrumentados Android PTY/JNI e sessão Ubuntu.
4. Build Debug, Release assinado e AAB, com verificação dos artefactos.
5. Num dispositivo ARM64: instalar Ubuntu, atualizar APT, instalar ferramentas base/Node 22, instalar cada agente escolhido, validar a versão, autenticar e executar tarefa de teste.
6. Testar múltiplas sessões, divisão de terminal, histórico, Unicode, atalhos de teclado, Ctrl+C e alternância entre Ubuntu e Android Shell.

O terminal não é declarado concluído até os testes CI e os testes no dispositivo real estarem concluídos.
