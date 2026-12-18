# Arquitetura - AMATCH STUDIO CODE

## Principio de engenharia (importante)

Esta e uma implementacao em desenvolvimento. As partes existentes usam
processos, rede e criptografia reais: `HttpDownloader` faz
requisicoes HTTP reais, `ZipArchiveExtractor`/`DebPackageExtractor` descompactam
bytes reais, `CppTaskExecutor`/`JavaTaskExecutor`/`KotlinTaskExecutor`/
`CppLinkExecutor`/os executores de packaging invocam o binario real via
`ProcessBuilder`, `DebugKeystoreProvisioner` gera um par de chaves RSA real
via `keytool`, `ApkAssembler` manipula bytes de .zip reais, e `ElfPrefixPatcher`
reescreve bytes reais de binarios ELF. Os testes unitarios usam substitutos
falsos (`FakeProcessRunner` etc.) - pratica padrao em qualquer projeto de
producao - mas nenhum desses fakes e usado fora dos testes. Quando uma URL ou
fonte de binario ainda nao foi verificada como real, isso e dito
explicitamente aqui em vez de fixada como se fosse definitiva.

Parte deste principio e revisar criticamente o que ja foi marcado como
"pronto": numa passada de revisao, tres bugs reais foram encontrados em
codigo que ja estava descrito como funcionando (ver "Bugs encontrados e
corrigidos" abaixo). Marcar algo como resolvido e depois achar um bug nele
nao e falha do processo - e o processo funcionando.

## Principio de UX (importante)

O setup de compiladores instala clang + dependencias Termux, JDK e ferramentas
de packaging num fluxo unico. O NDK oficial completo (cerca de 700 MB) e
baixado fora do app pelo usuario; o app localiza/importa o ZIP e extrai apenas
o sysroot necessario. O pacote pequeno `ndk-sysroot` do Termux fornece runtimes
do clang e nao substitui o NDK oficial. O setup opcional do Kotlin extrai o
compilador CLI 2.5.0 que o build inclui no APK; o plugin Compose e as bibliotecas
Android Compose/Material3 selecionadas continuam a ser descarregados. O asset
oficial tem 87,3 MB antes do empacotamento e o tamanho final do APK ainda precisa
de ser confirmado na CI. A UI mostra o progresso; URLs e versoes ficam no codigo.

## Limites do pipeline atual

O motor executa compiladores locais e produz APKs simples para um target por projeto. Ele nao executa Gradle de projetos importados, nao resolve dependencias Maven arbitrarias, nao mescla manifestos/recursos/assets do projeto, nao aplica flavors/plugins e nao oferece depuracao. O C++ NativeActivity inicial e um esqueleto sem tela. Os templates Java e Kotlin usam Activities com Views.

## Terminal integrado

`TerminalShellSession` mantem um shell interativo sobre o PTY nativo em C++
(`pty_core.cpp`), com emulador ConnectBot, sessoes por workspace,
redimensionamento, sinais e clipboard. Filas limitadas com contrapressao evitam
prender a thread da UI durante E/S volumosa. O shell usa o UID e as permissoes
da aplicacao Android; nao e root. O `PATH` herda o ambiente do app e nao inclui
automaticamente todas as toolchains privadas do IDE.

## Modulos

1. UI/Editor (:app) - Jetpack Compose.
2. Editor (`NativeCodeEditor`): `EditText` ainda apresenta e recebe edições, enquanto `document_core.cpp` guarda o documento UTF-16 numa piece table de implicit treap, com transações undo/redo e busca literal exata. O histórico limita cada pilha a 4 Mi unidades UTF-16 de payload e 10.000 transações por padrão; `setHistoryLimits` permite ajustar os valores e zero significa ilimitado. O tokenizador lexical, completions e engine de gramáticas ficam em C++20; as chamadas rodam em executores Kotlin separados e usam JNI. `grammar_engine.cpp` carrega 19 gramáticas JSON locais para C, C++, Java, Kotlin, Python, CMake, Gradle Groovy, JSON, XML/HTML, YAML, TOML, Markdown, Properties/INI, Shell, Makefile, JavaScript, TypeScript, CSS/SCSS/Less e SQL; reconhece nomes especiais como `CMakeLists.txt` e mantém estado de escopo por linha para reutilizar linhas sem alterações após a estabilização. São regras de highlighting comuns, não parsers completos; `.h` usa C++ por ser ambíguo. O subconjunto inclui `match`, `begin/end`, captures e includes de `#repository`/`$self`, com `std::regex` ECMAScript; não inclui Oniguruma, includes de outros scopes, substitutions ou paridade total TextMate. Sete temas JSON associam seletores de scope a cores/estilos e são usados também na prévia de código. O processamento ainda tira snapshot e reconstrói os intervalos do documento inteiro, e por isso não representa uma atualização total incremental por edição. O highlight ignora documentos acima de 350.000 unidades e as sugestões acima de 500.000 antes de criar snapshots JNI; cada fila tem no máximo um trabalho pendente. Layout, renderização, seleção e IME continuam no `EditText`; não há renderer nativo nem garantia de desempenho em arquivos grandes. O limite documental é 64 Mi unidades UTF-16.
3. Toolchains nativas on-device (dentro de :build-engine) - binarios reais rodando no ARM64 do aparelho.
4. Build Engine (:build-engine) - `BuildPlanner` + `BuildPipeline` orquestrando tudo fim-a-fim.
5. Packaging (dentro de :build-engine) - aapt2, D8, apksigner.
6. Project Model (:project-model) - formato `amatch.project.yaml`.
7. Gerenciamento local de projetos, explorador e editor Compose (:app).

## Reconstrução do núcleo em C++ (16-12-2026)

A migração começou por uma fronteira nativa separada, em vez de concentrar toda a lógica num único ficheiro ou num único alvo CMake.

- `:native-core` é um módulo Gradle Android Library independente e publica a biblioteca JNI `amatch_core`.
- `modules/workspace` valida caminhos relativos, raiz canónica, travessia de diretórios e links simbólicos.
- `modules/project` contém os tipos e as regras básicas do modelo de projetos Android.
- `modules/build` calcula a ordem determinística das tarefas e rejeita dependências inexistentes ou ciclos.
- `jni/native_core_jni.cpp` é a fronteira JNI. `NativeCore.kt` limita-se a carregar a biblioteca e expor chamadas tipadas à app.
- A validação nativa de caminhos já é chamada antes de mover/copiar itens no workspace.

**Estado real da migração:** esta é a primeira fatia funcional, não a reconstrução total. O editor, o orquestrador de IA, o executor de processos, o pipeline Kotlin/Java e o packaging ainda têm implementações Kotlin existentes. O PTY C++ continua no alvo nativo antigo da app para não alterar a sessão de terminal durante esta primeira migração. Não se deve descrever a IDE inteira como C++ até estes módulos serem migrados e os seus testes passarem.

A CI agora compila e executa testes C++ no host antes da build Android. Os módulos seguintes devem continuar separados: runtime de processos, toolchains, integração dos compiladores, packaging Android, editor/lexer e runtime de agentes. Cada módulo deve ter API pública pequena, dependências explícitas e testes nativos; Kotlin fica na UI Android e nos adaptadores das APIs do sistema (Activity, SAF, permissões, Keystore, voz e lifecycle).

## Bugs encontrados e corrigidos (revisao de integracao)

1. **`CachingToolchainProvisioner` escrevia no diretorio errado.** Derivava o
   diretorio de instalacao como `expectedBinaryPath.parentFile`, o que so
   funciona se o binario verificado estiver DIRETO na raiz da instalacao.
   Corrigido: `installRootDir` agora e um parametro explicito, nunca derivado.
2. **`TermuxToolchainInstaller` baixava so o pacote `clang`, sem as
   dependencias dele** (`libllvm`, `libc++`, etc.) - sem elas o binario falha
   ao carregar em tempo de execucao. Corrigido com
   `TermuxPackageIndexResolver.resolveDependencyClosure` (`AptIndexParser`
   interpreta `Depends` de verdade, inclusive alternativas `a | b`).
3. **`ElfPrefixPatcher` preenchia o espaco sobrando com bytes nulos**, o que
   cortaria qualquer caminho continuando depois do prefixo
   (`.../usr/lib/libc++_shared.so`). Corrigido para preencher com barras
   (`/`) extras; passou a processar em blocos (bibliotecas passam de 100 MB)
   e o `DebPackageExtractor` passou a tratar links simbolicos corretamente.

## Origens reais dos binarios (pesquisado, nao inventado)

- **aapt2 (RESOLVIDO E LIGADO)**: `.so` nativo arm64-v8a real, do ReVanced
  Manager, via `SingleFileInstaller` dentro de `PackagingToolsInstaller`.
- **javac + keytool / JDK (RESOLVIDO E LIGADO)**: `itsaky/openjdk-17-android`
  via `JdkInstaller`.
- **d8.jar e apksigner.jar (RESOLVIDO E LIGADO)**: extraidos do build-tools
  oficial via `AndroidRepositoryResolver.resolveLatestBuildToolsUrl()` +
  `FilteredZipExtractor.buildToolsJarsOnly()`.
- **android.jar (RESOLVIDO E LIGADO)**: `AndroidRepositoryResolver.resolvePlatformUrl(34)`
  + `FilteredZipExtractor.platformAndroidJarOnly()`.
- **kotlinc + Compose + Material3 (ligacao em validação)**: o diff atual gera
  no build o ZIP oficial JetBrains do compilador CLI Kotlin 2.5.0 e verifica o
  SHA-256 antes de o empacotar no APK; `KotlinInstaller` extrai o asset em vez
  de descarregar novamente o ZIP. Plugin Compose e um conjunto selecionado de
  artefactos Android continuam a vir via `MavenArtifactDownloader`.
  As coordenadas seguem o BOM `2025.12.01`: Kotlin 2.5.0, UI/runtime/foundation
  1.10.0, icones Android 1.7.8 e Material3 1.4.0. Um marcador do BOM invalida
  toolchains Compose anteriores. A lista continua curada, sem resolucao
  transitiva completa nem merge dos recursos Android no pipeline. Build/CI e
  tamanho final do APK ainda nao foram confirmados para o asset embutido.
  `KotlinTaskExecutor` passa `JAVA_HOME` via `EnvironmentProcessRunner`
  (o script oficial `kotlinc` exige isso no ambiente, nao aceita como
  argumento).
- **clang/C++ (RESOLVIDO E LIGADO)**: cadeia completa via Termux (clang +
  dependencias reais) + NDK oficial (sysroot).

NOTA HONESTA sobre Compose/Material3: a lista de bibliotecas em
`ComposeMaterial3Artifacts` e curada a dedo (nao e um resolvedor de
dependencias transitivas completo via POM) - cobre o necessario para telas
comuns de Compose+Material3; bibliotecas adicionais (navigation,
lifecycle-viewmodel-compose, etc.) exigiriam novas entradas ate um
resolvedor transitivo de verdade existir.

## Decisao: distribuicao do toolchain (CONFIRMADA)

- **Setup obrigatorio (`startCppSetup`)**: clang+dependencias Termux, JDK e ferramentas de packaging. O NDK oficial e obtido fora do app e importado na tela propria.
- **Kotlin (`startKotlinSetup`, opcional)**: extrai o compilador CLI empacotado no APK, depois descarrega o plugin Compose e o conjunto curado de bibliotecas; sem suporte geral a dependencias transitivas e recursos Android. A extração/empacotamento deste diff aguarda CI.
- Cada linguagem/ferramenta e extraida no seu proprio subdiretorio (`toolchain/cpp`, `toolchain/java`, `toolchain/kotlin`, `toolchain/packaging`).

## Estado atual

- [x] Scaffold do host app, project model (`:project-model`): parser, validacao, testes.
- [x] Build engine: `BuildPlanner`, toolchains das 3 linguagens, `CompositeTaskExecutor`, `ToolchainLayout`, `CachingToolchainProvisioner` (com `installRootDir` explicito).
- [x] Link C/C++ (`.o` -> `.so`): `CppLinkCommandBuilder` + `CppLinkExecutor`.
- [x] Packaging real: `Aapt2LinkExecutor`, `D8Executor`, `ApkSignerExecutor`, `DebugKeystoreProvisioner`, `ApkAssembler`.
- [x] `BuildPipeline`: orquestrador fim-a-fim, para na primeira falha.
- [x] Resolvedores dinamicos reais: `GitHubReleaseResolver`, `TermuxPackageIndexResolver` (+ `AptIndexParser`), `AndroidRepositoryResolver`, `MavenArtifactDownloader`.
- [x] Formatos de arquivo: `ZipArchiveExtractor`, `FilteredZipExtractor`, `TarXzExtractor`, `TarGzExtractor`, `DebPackageExtractor`, `DirectoryFlattener`, `AarClassesJarExtractor`, `ArchiveExtractors.forUrl`.
- [x] `PackagingToolsInstaller`, `JdkInstaller`, `KotlinInstaller` (bibliotecas Compose/Material3 curadas e alinhadas ao BOM do app) ligados em `ToolchainViewModel`; regressao de versoes coberta na CI.
- [x] Fundacao documental C++20 ligada ao editor por JNI, com testes host adicionados ao workflow e teste instrumentado Android; resultados precisam ser confirmados na CI.
- [x] Cadeia de C/C++ + JDK + packaging + Kotlin/Compose/Material3, com os bugs de integracao corrigidos, ligada no `:app`.
- [x] UI de setup 100% automatica (C/C++ obrigatorio) + popup opcional (Kotlin) + `HomeScreen`.
- [ ] Keystore de RELEASE nao existe - decisao do usuario, o app nao pode gerar isso sozinho com seguranca.
- [x] Tela de projetos locais, criação por modelos C++ Native/Kotlin Android, explorador e editor com salvamento.
- [x] Tela de toolchains com acionamento do setup opcional de Kotlin + Compose + Material3.
- [x] Build UI ligada ao `BuildPipeline`: manifesto minimo, expansao de fontes por glob, compilacao, DEX, APK debug assinado e instalacao do artefato.
- [ ] Recursos Android customizados e multiplos targets ainda nao sao empacotados pela UI.
- [ ] Importacao/exportacao de projetos via armazenamento compartilhado.

## Aviso: CI

O Gradle Wrapper esta versionado (`./gradlew`). O workflow de CI pode usar `gradle/actions/setup-gradle` + `./gradlew assembleDebug`.
