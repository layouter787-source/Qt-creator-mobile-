# Arquitetura do Terminal Global — QT Creator Mobile

Estado: especificação técnica inicial, antes da implementação do PTY completo.

## 1. Objetivo

O terminal deve ser uma ferramenta de desenvolvimento Android integrada à IDE, e não apenas uma caixa de texto que executa comandos isolados.

Requisitos fundamentais:

- Funcionar sem nenhum projeto aberto.
- Abrir por uma das três áreas principais: Projetos, Terminal e Configurações.
- Ter sessões de shell reais, interativas e persistentes enquanto a sessão estiver viva.
- Permitir múltiplos terminais independentes, cada um com diretório, ambiente, histórico e processos próprios.
- Executar ferramentas e compiladores instalados dentro do espaço privado da aplicação.
- Abrir e trabalhar em projetos existentes, criar novos projetos e pedir à IDE operações como build.
- Continuar disponível ao mudar entre a aba Terminal e o editor, sem matar o processo da sessão.
- Não exigir root, não escapar do sandbox Android e não instalar CLIs de agentes de IA nesta fase.

O terminal não será uma distribuição Linux completa nem um ambiente root. Os comandos serão executados com o UID e as permissões normais da aplicação Android.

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

O motor atual baseado em `ProcessBuilder` e `readLine()` deve ser substituído para sessões interativas.

O novo motor deverá:

- Criar um pseudoterminal real (PTY).
- Iniciar o shell filho ligado ao PTY, com stdin, stdout e stderr no mesmo terminal.
- Ler e escrever bytes continuamente, sem esperar por quebras de linha.
- Manter o processo vivo entre comandos e preservar o estado do shell.
- Alterar as dimensões do PTY sempre que o terminal muda de tamanho.
- Encaminhar Ctrl+C, Ctrl+D, sinais e encerramento para o processo/sessão correto.
- Detetar a saída do processo e libertar descritores e recursos.
- Terminar também os processos filhos quando a sessão for fechada.

A API Bionic do Android disponibiliza `openpty()` e `forkpty()` desde API 23. A aplicação tem atualmente `minSdk 26`, pelo que o requisito mínimo do PTY é compatível com a faixa atual. A implementação nativa deverá usar `forkpty`, `execve`, `read/write`, `ioctl(TIOCSWINSZ)`, `waitpid` e sinais, com JNI como ponte Kotlin/C++.

Referência: https://android.googlesource.com/platform/prebuilts/ndk/+/dev/platform/sysroot/usr/include/pty.h

### 4.2. Emulador VT/ANSI

PTY e emulador de terminal são coisas diferentes. O PTY transporta bytes e liga processos; o emulador interpreta sequências ANSI/VT e desenha a grelha de caracteres. Sem a segunda camada, aplicações interativas não são utilizáveis.

Capacidades necessárias:

- Cores ANSI 16/256 e truecolor, conforme a implementação escolhida.
- Cursor, posicionamento, apagar linhas/ecrã e scroll region.
- Ecrã alternativo para aplicações como editores de terminal.
- Scrollback com limite de memória e pesquisa.
- Redimensionamento e reflow de texto.
- Unicode, acentos, caracteres CJK e largura de caracteres.
- Links reconhecidos com abertura apenas após ação explícita do utilizador.
- Modos de teclado necessários para setas, Ctrl/Alt, colagem e aplicações interativas.
- Compatibilidade a testar com programas como `vim`, `less`, `htop`, `nano` e `tmux`; não declarar suporte antes dos testes.

#### Avaliação das bibliotecas

A escolha final será feita com um protótipo pequeno, sem alterar o minSdk nem importar código de licenças incompatíveis.

**Candidato A — Google vtfx**

- Projeto Android/JVM com UI Jetpack Compose, sem WebView e sem dependência de terceiros além de Kotlin/Compose.
- Implementa recursos modernos, incluindo truecolor, pesquisa no scrollback, IME e vários protocolos de terminal.
- Licença Apache 2.0.
- Limitações verificadas na documentação: minSdk 29, API pública ainda pré-1.0 e não publicada no Maven Central.

Como a app usa atualmente minSdk 26, vtfx não pode ser ligado diretamente sem uma decisão de compatibilidade ou uma adaptação testada. Não se deve baixar artificialmente o minSdk declarado pela biblioteca sem verificar o código e os testes.

Referência: https://github.com/google/vtfx

**Candidato B — terminal-emulator / terminal-view Apache 2.0**

- Bibliotecas Java usadas no ecossistema Termux e derivadas do Terminal Emulator para Android.
- A exceção de licença do projeto Termux identifica explicitamente estes módulos como Apache 2.0.
- Pode ser uma rota mais compatível com versões Android anteriores, mas a base histórica é mais antiga e deve ser testada quanto a recursos VT modernos, IME e manutenção.

Só os módulos e ficheiros com licença Apache 2.0 podem ser considerados para integração neste projeto. Não copiar a aplicação Termux completa nem código coberto pela licença GPL do projeto principal.

Referências:
- https://github.com/termux/termux-app/blob/master/LICENSE.md
- https://github.com/termux/termux-app/tree/master/terminal-emulator
- https://github.com/termux/termux-app/tree/master/terminal-view

**Critério de decisão:** executar a mesma bateria de testes e escolher a opção que cumpre o minSdk 26, IME/Gboard, desempenho e recursos requeridos. Se nenhuma cumprir, criar um adaptador próprio e limitar explicitamente os recursos suportados, em vez de fingir compatibilidade.

### 4.3. Ponte nativa

Proposta de interface interna:

- `createSession(cwd, env, rows, columns)`
- `write(sessionId, bytes)`
- `resize(sessionId, rows, columns)`
- `sendSignal(sessionId, signal)`
- `readEvents(sessionId)`
- `closeSession(sessionId)`

A implementação deverá ter uma thread de I/O por sessão ou um mecanismo de multiplexagem equivalente, sem bloquear a thread principal da UI. Os dados devem ser enviados em blocos, preservando bytes e sequências de controlo.

### 4.4. Gestão de sessões

`TerminalSessionManager` será o dono das sessões enquanto o processo da app estiver vivo. A UI apenas subscreve os estados e envia eventos de teclado.

- A navegação não cria nem destrói shells por acidente.
- A rotação e redimensionamento alteram as dimensões do PTY, não recriam o processo.
- A aplicação mantém o scrollback em memória com limites por sessão.
- Quando o processo terminar, a sessão mostra o código de saída e permite iniciar outra.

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

### Comandos integrados QTCM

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

O PTY e o emulador VT/ANSI continuam a ser requisitos próprios do Terminal; esta primeira TUI de agentes usa invocação CLI não interativa e ainda não incorpora os TUIs originais dos fornecedores.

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
