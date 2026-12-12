# Matriz de migração — `main` @ 1781de6 → `codex/amatch-creator-development`

Regra: **nenhum merge cego dos 183 commits**. Cada item abaixo é adotado por commit seletivo,
com teste, depois de revisado. Esta matriz cobre só `build-engine/.../buildengine`.

> Metodologia e limite: a comparação de arquivos foi feita listando as duas branches e, nos itens
> marcados "lido", abrindo o código. Itens marcados "diferença de tamanho" só indicam que o arquivo
> mudou; **não foram lidos** e não devem ser considerados revisados.

## Arquivos novos na branch codex

| Arquivo | Estado | Decisão |
|---|---|---|
| `NdkRuntimeLibrariesInstaller.kt` | não lido | Revisar; útil para runtime C++ no APK (sysroot ≠ runtime). Adotar depois de ler. |
| `ToolchainRequirements.kt` | não lido | Revisar; provável base da matriz de dependências por projeto. |

## Arquivos alterados (tamanho main → codex)

| Arquivo | main → codex (bytes) | Estado | Decisão |
|---|---|---|---|
| `RemoteToolchainInstaller.kt` (HttpDownloader) | 9451 → 12756 | **lido** | **Adotado** (commit `08f6289`): retries com backoff, Content-Range estrito, 206 sem offset, arquivo vazio. Mantidos: guard de zip-slip (ausente na codex) e `RangeValidation` testado. |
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

## Arquivos iguais em tamanho (provavelmente inalterados)

`ApkAssembler`, `AptIndex`, `ArchiveFormats`, `BuildPipeline`, `DebPackageExtractor`, `DownloadProgress`,
`ElfPrefixPatcher`, `LanguageTaskExecutors` (±), `LinkExecutor`, `MavenArtifacts`, `NdkArchiveFinder`,
`NdkConfig`, `NdkSysrootImporter` (10956 = 10956), `PackagingInstallers`, `PackagingLayout` (±),
`ProcessRunner` (±), `TaskExecutor`, `ToolchainLayout`, `ToolchainPaths`, `ToolchainProvisioner`, `ToolchainStage`.

Tamanho igual não prova conteúdo igual; é só um indicativo.

## Fora do `build-engine` (não comparado ainda)

`app/` (MainActivity, ToolchainViewModel, FirstLaunchToolchainDialog, MandatoryCppSetupOverlay,
ProjectBuilder, BundledKotlinInstaller), `ai-client/`, `project-model/`, workflows.

## Lacunas encontradas em `main` (confirmadas por leitura)

1. `CachingToolchainProvisioner`: só `exists()` → **tratado** (commit `8756491`): manifesto SHA-256 opt-in.
   Ainda **não ligado** às chamadas reais (`BuildPipelineFactory`/app); falta definir `requiredFiles` por ferramenta.
2. `ZipArchiveExtractor` sem proteção zip-slip → **corrigido** (`30e8841`). A codex também não tinha.
3. `NdkSysrootImporter.finish`: apaga o sysroot antigo antes de renomear o novo; se o rename e a cópia
   falharem, fica sem sysroot (rollback incompleto). **Pendente.**
4. `TermuxToolchainInstaller` ignora `DependencyClosure.unresolved`. **Pendente** (precisa de teste em aparelho).
5. JDK baixado sem hash. **Pendente.**
