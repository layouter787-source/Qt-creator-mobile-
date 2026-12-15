# Matriz de migração — `main` @ 1781de6 → `codex/amatch-creator-development`

Regra: **nenhum merge cego dos 183 commits**. Cada item abaixo é adotado por commit seletivo,
com teste, depois de revisado. Esta matriz cobre só `build-engine/.../buildengine`.

> Metodologia e limite: a comparação de arquivos foi feita listando as duas branches e, nos itens
> marcados "lido", abrindo o código. Itens marcados "não lido" só indicam que o arquivo mudou (diferença
> de tamanho); **não foram revisados**. Nada foi executado em aparelho; a validação é a CI do push.

### Revisão posterior no commit `0c6b667`

A tabela acima preserva o retrato histórico da migração. Na revisão posterior deste branch, os seguintes
estados foram confirmados diretamente no código:

- `TermuxToolchainInstaller` interrompe antes do download quando `DependencyClosure.unresolved` não está vazio; `TermuxToolchainInstallerTest` cobre o caso.
- Kotlin usa `CachingToolchainProvisioner` e manifesto com ficheiros obrigatórios e versão `2.5.0`; isto verifica presença/identidade local, mas não autentica o ZIP remoto por hash.
- `NdkRuntimeLibrariesInstaller` verifica `libunwind.a` e `libatomic.a` depois de instalar `ndk-sysroot`. A própria implementação regista que a entrega desses ficheiros pelo repositório Termux ainda precisa de validação em aparelho.
- O NDK oficial completo continua a ser obtido fora do app; o app importa somente o sysroot escolhido pelo utilizador. Não é o mesmo pacote `ndk-sysroot` do repositório Termux.

Continuam pendentes a autenticação do download do JDK, a instalação transacional de todos os toolchains e a validação física dos runtimes/artefactos Android. CI verde não elimina essas limitações.

## Arquivos novos na branch codex

| Arquivo | Estado | Decisão |
|---|---|---|
| `NdkRuntimeLibrariesInstaller.kt` | não lido | Revisar; útil para runtime C++ no APK (sysroot ≠ runtime). |
| `ToolchainRequirements.kt` | não lido | Revisar; provável base da matriz de dependências por projeto. |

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
| 1 | `CachingToolchainProvisioner` só checava `exists()` | **Tratado.** Manifesto SHA-256 por ferramenta (`.install-manifest-<toolId>`), ligado em `ToolchainViewModel.runStep` para clang, jdk, aapt2 e android-jar (`4663a506`). Registra o hash só do binário principal; versão fica "nao registrada". Manifesto inválido remove apenas os arquivos do manifesto e os marcadores de pacote Termux (não apaga o sysroot do NDK que mora em `cpp/`). Kotlin **não** foi ligado. |
| 2 | `ZipArchiveExtractor` sem proteção zip-slip | **Corrigido** (`30e8841`). A codex também não tinha. |
| 3 | `NdkSysrootImporter`: apagava o sysroot antigo antes de trocar | **Corrigido** (`63d42e3`): backup `.old`, restauração em falha e recuperação se o app morrer no meio. |
| 4 | `TermuxToolchainInstaller` ignora `DependencyClosure.unresolved` | **Pendente** (precisa de teste em aparelho). |
| 5 | JDK baixado sem hash | **Pendente.** |
| 6 | Instalação sem staging/ativação atômica | **Pendente** (o manifesto detecta corrupção, mas não torna a instalação transacional). |

## Efeitos a observar no primeiro uso em aparelho

- Instalações existentes não têm manifesto: ele é gravado na próxima execução do setup, a partir do que já está no disco (não prova que o que estava lá era íntegro).
- O hash do binário principal é recalculado a cada `ensureAvailable` (custo proporcional ao tamanho do `clang`).
