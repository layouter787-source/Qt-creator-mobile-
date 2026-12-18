# AMATCH STUDIO CODE

IDE Android no dispositivo para desenvolvimento nativo em C, C++, Java e Kotlin. O app prepara toolchains reais e oferece projetos locais, terminal PTY, agentes de programação e um editor próprio construído com componentes nativos Android.

## Estado do aplicativo

- Setup obrigatório de C/C++, JDK e ferramentas Android com progresso.
- Tela de projetos locais com modelos C++ NativeActivity, Kotlin Views e Java Views.
- Arquivo `amatch.project.yaml` criado para cada projeto.
- Explorador de arquivos e editor próprio com abas, salvamento local, desfazer/refazer, localizar/substituir e realce lexical.
- Build no dispositivo: pipeline simples para projetos `amatch.project.yaml` e QBuild para workspaces multimódulo declarados em `amatch.build.yaml`.
- Terminal Android interativo com PTY, múltiplas sessões e entrada móvel; agentes externos abrem as TUIs oficiais quando o CLI e a autenticação estão disponíveis.
- Chat de IA em ecrã completo, temas da IDE, Intelligent UI QDL e ferramentas de workspace/terminal com confirmação antes de escrita ou execução de comandos.
- Instalação do APK gerado a partir do app.
- Tela de toolchains com Kotlin opcional: o diff atual empacota o ZIP oficial do compilador no APK; plugin Compose e bibliotecas são obtidos quando o utilizador ativa Kotlin.
- Motor de compilação e empacotamento real no módulo `:build-engine`.

O pipeline simples gera um manifesto Android mínimo automaticamente, compila as fontes declaradas e assina com chave debug. QBuild dá suporte a um grafo declarado de módulos Android/JVM/nativos, com limites documentados em `docs/QBUILD.md`; nenhum dos dois executa scripts ou plugins Gradle arbitrários.

Os projetos ficam em `files/projects` no armazenamento privado do app. Importação/exportação por armazenamento compartilhado ainda não está implementada. A assinatura debug serve para instalar e testar, não para publicar na Play Store.

Veja `docs/ARCHITECTURE.md` para arquitetura e estado dos módulos.

## Núcleo atual do editor

O módulo `app/src/main/cpp` contém o modelo documental C++20 (piece table persistente, transações undo/redo com limites padrão de 4 Mi unidades UTF-16 e 10.000 transações por pilha, busca e offsets UTF-16), tokenizador lexical e uma engine limitada de gramáticas por escopo. JNI mantém handles opacos por documento e transporta intervalos e scopes para o Kotlin. Kotlin fornece a tela, as barras e o IME; `EditText` ainda desenha e mantém uma cópia de exibição do texto. O realce ignora ficheiros acima de 350.000 unidades e as sugestões acima de 500.000; ambas as filas de trabalho são limitadas. A engine suporta um subconjunto próprio de `match`, `begin/end`, captures e includes locais, com expressões ECMAScript e estado reutilizável por linha; não implementa Oniguruma nem compatibilidade completa com TextMate. Ainda cria snapshot e devolve todos os intervalos do documento a cada chamada.

O editor inclui 19 gramáticas locais para C, C++, Java, Kotlin, Python, CMake, Gradle Groovy, JSON, XML/HTML, YAML, TOML, Markdown, Properties/INI, Shell, Makefile, JavaScript, TypeScript, CSS/SCSS/Less e SQL em `app/src/main/assets/grammars`. Elas aplicam regras comuns de cada linguagem; não são parsers completos, e `.h` usa a gramática C++ por ser uma extensão ambígua. Há também sete temas JSON por escopo em `app/src/main/assets/themes` (Dark+, Light+, Monokai, Dracula, One Dark, Solarized e GitHub Dark). A prévia de código usa os mesmos scopes e temas. Os arquivos seguem um subconjunto documentado da estrutura TextMate; não são gramáticas oficiais completas e `std::regex` ECMAScript não aceita a sintaxe Oniguruma.

O build gera e verifica por SHA-256 o asset oficial do compilador CLI Kotlin 2.5.0 (~87,3 MB) antes de o incluir no APK. Essa mudança está no workspace e aguarda CI para confirmar a integração e o tamanho final. A instalação opcional ainda transfere o plugin Compose e as bibliotecas selecionadas.

Para adicionar uma gramática, coloque um JSON com `scopeName`, `fileTypes` e regras `match` ou `begin/end` em `app/src/main/assets/grammars`; a engine valida e carrega esses arquivos pelo JNI. Para personalizar cores, acrescente um tema JSON com o `id` de uma das sete paletas e regras `scope`/`settings` em `app/src/main/assets/themes`. Os seletores compostos básicos e estilos bold/italic são suportados; escopos externos e a especificação completa de temas TextMate continuam fora do suporte atual.

O handoff para a próxima sessão está em [`docs/EDITOR_CODEX_HANDOFF.md`](docs/EDITOR_CODEX_HANDOFF.md).

## Compilar o app Android

```sh
./gradlew :app:assembleDebug
```

O APK debug fica em `app/build/outputs/apk/debug/app-debug.apk`.


## Limites atuais

O app é uma IDE móvel em evolução, com editor próprio, explorador, busca/substituição, terminal, agente de IA e pipeline próprio para gerar APKs a partir dos modelos incluídos. Os projetos podem usar o fluxo simples ou declarar um grafo QBuild.

O app não executa Gradle de projetos arbitrários e ainda não tem paridade total com Qt Creator ou VS Code. Veja `docs/CODEASSIST_REFERENCE_AUDIT.md` e `docs/QBUILD.md` para os limites de análise semântica, SDKs, painéis, plugins, flavors e projetos Android complexos.

## Agente de IA

O painel de IA inclui planeamento de tarefas, skills em `SKILL.md`, leitura/pesquisa/abertura de ficheiros, propostas de escrita com aprovação, comandos de terminal aprovados, compilação Debug/Release pelo motor da IDE, pesquisa Web oficial, documentos, voz e renderização QDL nativa. O Terminal também integra TUIs externos de Codex, Claude Code e Antigravity quando compatíveis.

A pesquisa Web e a transcrição exigem uma chave OpenAI válida. A voz atual é gravação e transcrição, não conversa Realtime contínua. A geração de PDF é local e exige aprovação antes de criar/substituir o ficheiro. Consulte `docs/AI_AGENT_AND_INTELLIGENT_UI.md` para o funcionamento, ferramentas e limitações.
