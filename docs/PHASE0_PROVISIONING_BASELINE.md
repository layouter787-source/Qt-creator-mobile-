# Fase 0 — Baseline de provisionamento (main @ 1781de6)

Estado: **em andamento**. Este documento registra apenas o que foi lido no código desta branch
(criada a partir de `main` @ `1781de6efe927a01b4dca5efb6b0ed83a49732a5`). Nada aqui foi executado
em aparelho; build/CI ainda não foram reproduzidos nesta branch.

## Mapa de arquivos de provisionamento (`build-engine/.../buildengine`)

| Área | Arquivos |
|---|---|
| Orquestração | `ToolchainProvisioner`, `ToolchainStage`, `ToolchainLayout`, `ToolchainPaths`, `RemoteToolchainInstaller` |
| Clang / prefixo Termux | `TermuxToolchainInstaller`, `TermuxPackageIndexResolver`, `AptIndex`, `DebPackageExtractor`, `ElfPrefixPatcher`, `ArchiveFormats` |
| JDK | `GitHubReleaseResolver`, `RemoteToolchainInstaller` |
| Packaging Android | `AndroidRepositoryResolver`, `PackagingToolsInstaller`, `PackagingInstallers`, `PackagingConfigs`, `PackagingLayout`, `FilteredZipExtractor` |
| NDK sysroot | `NdkSysrootImporter`, `NdkArchiveFinder`, `NdkConfig` |
| Kotlin / Compose | `KotlinInstaller`, `MavenArtifacts` |
| Build | `BuildPipeline`, `BuildPipelineFactory`, `BuildPlanner`, `ApkAssembler`, `Cpp*CommandBuilder`, `LanguageCompileCommandBuilders`, `LanguageTaskExecutors`, `PackagingExecutors`, `LinkExecutor`, `ProcessRunner`, `TaskExecutor`, `DebugKeystoreProvisioner` |

## Confirmado no código

- `CachingToolchainProvisioner.ensureAvailable()` só verifica `File(expectedBinaryPath).exists()`.
  Se o binário existe, nada é instalado nem revalidado (sem manifesto, versão, hash ou probe de execução).
- `TermuxToolchainInstaller` instala direto em `installRootDir` (sem staging/ativação atômica/rollback).
  Uma falha no meio deixa árvore parcial; os marcadores `.completed-packages/<pkg>` servem para retomar,
  mas não provam integridade do conteúdo extraído.
- Tamanho e SHA-256 do `.deb` são validados **quando o índice APT os fornece** (`verifyPackage`).
- O patch de prefixo (`ElfPrefixPatcher`) roda só no fim, em `usr/bin`, `usr/lib`, `usr/libexec`, `usr/etc`.
  Exige prefixo final com no máximo 31 caracteres (`requirePrefixFits`), daí o alias
  `/data/data/<pkg>/files/usr` e o limite de applicationId curto (≤ 10 caracteres).
- O alias é um symlink recriado a cada instalação (`PrefixAliasLinker`).
- O índice vem de `https://packages.termux.dev/apt/termux-main`; não é o bootstrap oficial do Termux.

## Ainda não verificado (precisa de leitura/execução)

- Cobertura real de `TermuxPackageIndexResolver` (virtual packages, Pre-Depends, conflitos).
- `NdkSysrootImporter`: staging `.importing`, zip-slip e fallback por stream (descritos no relatório).
- `RemoteToolchainInstaller`: retoma por Range, locks e tratamento de 200/206/416.
- Diferença exata contra `codex/amatch-creator-development` (matriz de migração pendente).
- Reprodução do build CI e do run 44233897799.

## Próximos passos (Fase 0/1)

1. Reproduzir o workflow de CI nesta branch (Debug APK, Release APK assinado, AAB).
2. Ler `NdkSysrootImporter`, `RemoteToolchainInstaller`, `TermuxPackageIndexResolver`.
3. Escrever `docs/MIGRATION_MATRIX.md` (main vs codex/amatch-creator-development), com commits seletivos.
4. Fase 1: manifesto de instalação + validação por probe + instalação transacional (staging/rollback).
