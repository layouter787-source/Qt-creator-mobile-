# Arquitetura - AMATCH Studio Code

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

O unico trabalho que o usuario tem em qualquer setup de toolchain e ESPERAR.
O setup obrigatorio (`startCppSetup`) encadeia CINCO downloads internos -
clang + dependencias (Termux), sysroot (NDK oficial), JDK, e as ferramentas
de packaging (aapt2 + build-tools + platform) - tudo como um UNICO fluxo
silencioso. O setup opcional do Kotlin baixa kotlinc, o plugin Compose e um conjunto curado
de bibliotecas Compose/Material3. Isso nao e um resolvedor Maven completo e o
pipeline ainda nao mescla recursos Android dessas bibliotecas. A UI mostra o
progresso de cada setup; URLs e versoes sao mantidas no codigo.

## Limites do pipeline atual

O motor QBuild executa compiladores locais e constrói um APK por workspace com um único módulo Android application. Suporta módulos Android/Java, dependências de projeto, Maven com versões fixas e transitivas, JAR/AAR, compilação JVM e nativa, merge de manifestos, recursos, geração de R.java, assets, JNI, AAPT2, D8 e assinatura. Não executa scripts, plugins nem tarefas Gradle importadas. O importador de ZIP traduz apenas um subconjunto estático de settings/build scripts convencionais e preserva os ficheiros Gradle originais. Flavors, sourceSets personalizados, buildTypes personalizados, BOMs, versões dinâmicas, CMake/ExternalNativeBuild, KAPT/KSP, geração de código, múltiplos módulos app, depuração e tarefas Gradle arbitrárias continuam fora do suporte. O toolchain instalado utiliza Android Platform API 34 e minSdk mínimo 26.

## Terminal integrado

O painel Terminal e uma consola de comandos do projeto que executa cada linha com
`/system/bin/sh -c`, usando a pasta do projeto como diretório inicial. A saída
de stdout/stderr é apresentada enquanto o processo corre; o diretório de trabalho
é recuperado entre comandos. Há interrupção de processo e sugestões simples de
comandos/nomes de ficheiros.

Limites intencionais da primeira implementação:
- Não é ainda um emulador PTY/TTY completo; aplicações de ecrã inteiro como
  editores de terminal e ferramentas que dependem de um terminal real não são
  suportadas.
- Cada comando é executado num processo shell separado. O diretório atual é
  preservado, mas variáveis/exportações, aliases, funções e outros estados de
  shell não persistem entre comandos.
- O ambiente herda o PATH do processo Android; as toolchains privadas do IDE
  ainda não são automaticamente acrescentadas ao PATH da consola.
- O shell corre com o UID e as permissões da aplicação Android. Não é root nem
  tem acesso irrestrito aos dados de outras aplicações.

## Modulos

1. UI/Editor (:app) - Jetpack Compose.
2. Editor nativo (`NativeCodeEditor`): realce lexical com cores e suporte aos grupos Kotlin/Java, C/C++, JavaScript/TypeScript, Python, Rust, Go, Swift, C#, PHP, Ruby, Dart, SQL, Lua, Shell, XML/HTML, JSON, YAML, TOML, CSS e CMake. A conclusao atual e local (palavras-chave + identificadores do ficheiro); LSP, resolucao de tipos e diagnosticos semanticos ainda nao estao integrados.
3. Toolchains nativas on-device (dentro de :build-engine) - binarios reais rodando no ARM64 do aparelho.
4. Build Engine (:build-engine) - `BuildPlanner` + `BuildPipeline` orquestrando tudo fim-a-fim.
5. Packaging (dentro de :build-engine) - aapt2, D8, apksigner.
6. Project Model (:project-model) - formato `qtcm.project.yaml`.
7. Gerenciamento local de projetos, explorador e editor Compose (:app).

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
- **kotlinc + Compose + Material3 (RESOLVIDO E LIGADO)**: distribuicao
  oficial JetBrains (`kotlinc`) via `GitHubReleaseResolver`, MAIS o plugin
  compilador do Compose e as bibliotecas `androidx.compose.*`/`material3`
  baixadas via `MavenArtifactDownloader` (Google Maven / Maven Central - o
  mesmo repositorio que o Gradle usa), extraindo `classes.jar` de cada
  `.aar` com `AarClassesJarExtractor`. Versoes reais confirmadas: Kotlin
  2.4.0, Compose runtime/ui/foundation 1.12.0, Material3 1.4.0.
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

- **Setup obrigatorio (`startCppSetup`)**: clang+dependencias, sysroot, JDK e ferramentas de packaging - sequencia silenciosa, sem perguntar nada.
- **Kotlin (`startKotlinSetup`, opcional)**: kotlinc, plugin Compose e conjunto curado de bibliotecas; sem suporte geral a dependencias transitivas e recursos Android.
- Cada linguagem/ferramenta e extraida no seu proprio subdiretorio (`toolchain/cpp`, `toolchain/java`, `toolchain/kotlin`, `toolchain/packaging`).

## Estado atual

- [x] Scaffold do host app, project model (`:project-model`): parser, validacao, testes.
- [x] Build engine: `BuildPlanner`, toolchains das 3 linguagens, `CompositeTaskExecutor`, `ToolchainLayout`, `CachingToolchainProvisioner` (com `installRootDir` explicito).
- [x] Link C/C++ (`.o` -> `.so`): `CppLinkCommandBuilder` + `CppLinkExecutor`.
- [x] Packaging real: `Aapt2LinkExecutor`, `D8Executor`, `ApkSignerExecutor`, `DebugKeystoreProvisioner`, `ApkAssembler`.
- [x] `BuildPipeline`: orquestrador fim-a-fim, para na primeira falha.
- [x] Resolvedores dinamicos reais: `GitHubReleaseResolver`, `TermuxPackageIndexResolver` (+ `AptIndexParser`), `AndroidRepositoryResolver`, `MavenArtifactDownloader`.
- [x] Formatos de arquivo: `ZipArchiveExtractor`, `FilteredZipExtractor`, `TarXzExtractor`, `TarGzExtractor`, `DebPackageExtractor`, `DirectoryFlattener`, `AarClassesJarExtractor`, `ArchiveExtractors.forUrl`.
- [x] `PackagingToolsInstaller`, `JdkInstaller`, `KotlinInstaller` (com bibliotecas Compose/Material3 curadas) implementados, testados, e ligados em `ToolchainViewModel`.
- [x] Cadeia de C/C++ + JDK + packaging + Kotlin/Compose/Material3, com os bugs de integracao corrigidos, ligada no `:app`.
- [x] UI de setup 100% automatica (C/C++ obrigatorio) + popup opcional (Kotlin) + `HomeScreen`.
- [ ] Keystore de RELEASE nao existe - decisao do usuario, o app nao pode gerar isso sozinho com seguranca.
- [x] Tela de projetos locais, criação por modelos C++ Native/Kotlin Android, explorador e editor com salvamento.
- [x] Tela de toolchains com acionamento do setup opcional de Kotlin + Compose + Material3.
- [x] QBuild multi-módulo ligado ao `ProjectBuilder`: compilação JVM/nativa, dependências Maven/JAR/AAR, merge de manifestos/recursos/assets, AAPT2, D8, JNI, APK e assinatura.
- [x] Importação de ZIP Android Gradle por Storage Access Framework, extração com limites e proteção contra path traversal, tradução estática e preservação dos scripts originais.
- [ ] Execução completa do Gradle Wrapper, plugins, flavors, sourceSets personalizados, múltiplos módulos application e depuração.
- [ ] Exportação de projetos para armazenamento partilhado.

## Aviso: CI

O Gradle Wrapper esta versionado (`./gradlew`). O workflow de CI pode usar `gradle/actions/setup-gradle` + `./gradlew assembleDebug`.
