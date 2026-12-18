# Matriz de migração — `main` @ 1781de6 → `codex/amatch-creator-development`

Regra: **nenhum merge cego dos 183 commits**. Cada item abaixo é adotado por commit seletivo,
com teste, depois de revisado. Esta matriz cobre só `build-engine/.../buildengine`.

> Metodologia e limite: a comparação de arquivos foi feita listando as duas branches e, nos itens
> marcados "lido", abrindo o código. Itens marcados "não lido" só indicam que o arquivo mudou (diferença
> de tamanho); **não foram revisados**. Nada foi executado em aparelho. A CI do estado atual não foi
> observada; nesta sessão não houve build/teste local nem push.

### Revisão estática posterior no workspace `b7010aa` (17/12/2026)

A tabela acima preserva o retrato histórico da migração. Na revisão posterior deste branch, os seguintes
estados foram confirmados diretamente no código:

- `TermuxToolchainInstaller` interrompe antes de descarregar quando `DependencyClosure.unresolved` não está vazio; há teste unitário, ainda sem resultado de CI deste workspace.
- Quando o índice APT fornece `Size` e/ou `SHA256`, o `.deb` é conferido antes da extração. Se o repositório omitir esses campos, não há uma verificação independente equivalente.
- Kotlin usa `CachingToolchainProvisioner`, ficheiros obrigatórios e manifesto SHA-256. O diff atual também adiciona o ZIP oficial do compilador Kotlin 2.5.0 como asset gerado no build, com checksum fixo; o instalador passa a extraí-lo localmente. Plugin Compose e bibliotecas continuam a ser descarregados. Essa alteração ainda aguarda CI e inspeção do APK.
- `NdkRuntimeLibrariesInstaller` verifica `libunwind.a` e `libatomic.a` depois de instalar `ndk-sysroot`. A própria implementação regista que a entrega desses ficheiros pelo repositório Termux ainda precisa de validação em aparelho.
- O NDK oficial completo continua a ser obtido fora do app; o app importa somente o sysroot escolhido pelo utilizador. Não é o mesmo pacote `ndk-sysroot` do repositório Termux.

Continuam pendentes uma transação única para ativar toolchains, validação física dos runtimes/artefactos Android e confirmação do tamanho real do APK. O JDK usa pacotes Termux e a validação de integridade depende dos campos SHA/tamanho presentes no índice. CI verde não elimina as limitações de aparelho.

## Arquivos novos na branch codex

| Arquivo | Estado | Decisão |
|---|---|---|
| `NdkRuntimeLibrariesInstaller.kt` | lido | Verifica `libunwind.a`/`libatomic.a`; falta confirmar a entrega física pelo pacote Termux no aparelho. |
| `ToolchainRequirements.kt` | ausente neste checkout | Não há arquivo para rever; não inferir que exista uma matriz de requisitos por projeto. |

## Arquivos alterados (tamanho main → codex)

| Arquivo | main → codex (bytes) | Estado | Decisão |
|---|---|---|---|
| `RemoteToolchainInstaller.kt` (HttpDownloader) | 9451 → 12756 | **lido** | **Adotado** (`08f6289`): retries com backoff, Content-Range estrito, 206 sem offset, arquivo vazio. Mantidos: guard de zip-slip (ausente na codex) e `RangeValidation` testado. |
| `DebugKeystoreProvisioner.kt` | 2051 → 6509 | não lido | Revisar (assinatura in-process / tagged pointers). Não adotar sem teste em aparelho. |
| `PackagingExecutors.kt` | 2265 → 6941 | não lido | Revisar (apksig in-process). |
| `PackagingCommandBuilders.kt` | 1571 → 3115 | não lido | Revisar. |
| `PackagingConfigs.kt` | 792 → 1353 | não lido | Revisar (compileSdk/minSdk/targetSdk selecionáveis). |
| `PackagingToolsInstaller.kt` | 3407 → 4375 | não lido | Revisar. |
| `AndroidRepositoryResolver.kt` | 3800 → 4123 | não lido | Revisar (resolução por SDK). |
| `KotlinInstaller.kt` | 6723 → 7665 | não lido | Revisar; esclarecer "Kotlin embutido" vs download. |
| `TermuxToolchainInstaller.kt` | 7511 → 8059 | não lido | Revisar antes de mexer em `unresolved`. |
| `TermuxPackageIndexResolver.kt` | 2838 → 3258 | não lido | Revisar. |
| `GitHubReleaseResolver.kt` | 3320 → 4182 | não lido | Revisar (JDK). |
| `BuildPipelineFactory.kt`, `BuildPlanner.kt` | 3470→3865, 4711→4887 | não lido | Revisar (build sob demanda). |
| `CppLinkCommandBuilder.kt`, `LanguageCompileCommandBuilders.kt`, `LanguageToolchainConfigs.kt` | vários | não lido | Revisar (libunwind.a, runtime). |
| `FilteredZipExtractor.kt` | 2417 → 2458 | não lido | Revisar. |

## Iguais em tamanho (provavelmente inalterados; não prova conteúdo igual)

`ApkAssembler`, `AptIndex`, `ArchiveFormats`, `BuildPipeline`, `DebPackageExtractor`, `DownloadProgress`,
`ElfPrefixPatcher`, `LinkExecutor`, `MavenArtifacts`, `NdkArchiveFinder`, `NdkConfig`, `NdkSysrootImporter`,
`PackagingInstallers`, `ToolchainLayout`, `ToolchainPaths`, `ToolchainProvisioner`, `ToolchainStage`
(e, com pequena diferença, `LanguageTaskExecutors`, `PackagingLayout`, `ProcessRunner`).

## Fora do `build-engine` (não comparado ainda)

`app/` (MainActivity, ToolchainViewModel, FirstLaunchToolchainDialog, MandatoryCppSetupOverlay,
ProjectBuilder, BundledKotlinInstaller), `ai-client/`, `project-model/`, workflows.

## Lacunas encontradas em `main` (confirmadas por leitura) e estado

| # | Lacuna | Estado |
|---|---|---|
| 1 | `CachingToolchainProvisioner` só checava `exists()` | **Tratado no código atual.** Manifesto SHA-256 por ferramenta com ficheiros obrigatórios; o fluxo Kotlin também declara runtime jars, versão e BOM. A alteração atual do ZIP bundled ainda precisa de CI. |
| 2 | `ZipArchiveExtractor` sem proteção zip-slip | **Corrigido** (`30e8841`). A codex também não tinha. |
| 3 | `NdkSysrootImporter`: apagava o sysroot antigo antes de trocar | **Corrigido** (`63d42e3`): backup `.old`, restauração em falha e recuperação se o app morrer no meio. |
| 4 | `TermuxToolchainInstaller` ignora `DependencyClosure.unresolved` | **Corrigido no código atual**: interrompe antes do download; há teste unitário. Resultado de CI/dispositivo ainda não confirmado. |
| 5 | JDK baixado sem hash | **Reformulado**: JDK vem do APT Termux; SHA/tamanho são verificados quando o índice os publica. A garantia cai quando esses metadados faltam; não há validação física nesta revisão. |
| 6 | Instalação sem staging/ativação atômica | **Pendente** (o manifesto detecta corrupção, mas não torna a instalação transacional). |

## Efeitos a observar no primeiro uso em aparelho

- Instalações existentes não têm manifesto: ele é gravado na próxima execução do setup, a partir do que já está no disco (não prova que o que estava lá era íntegro).
- O hash do binário principal é recalculado a cada `ensureAvailable` (custo proporcional ao tamanho do `clang`).
