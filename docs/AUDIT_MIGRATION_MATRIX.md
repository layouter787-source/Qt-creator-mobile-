# Matriz de migração — Auditoria de 12/12/2026

Esta branch deriva exclusivamente de `main` no commit `1781de6efe927a01b4dca5efb6b0ed83a49732a5`. Não incorpora automaticamente commits de `codex/amatch-creator-development` nem de outras branches.

## Escopo fechado

As linguagens principais selecionáveis são apenas Kotlin, Java, C e C++. XML, Gradle, TOML, JSON, YAML, Markdown, CMake, manifests e recursos são formatos auxiliares. Uma extensão desconhecida deve ser apresentada como auxiliar/desconhecida e nunca deve provocar a instalação de um compilador novo.

## Entregas desta fase

| Área | Estado | Evidência |
| --- | --- | --- |
| Baseline histórico | concluído | Branch criada no SHA histórico; `main` não foi alterada. |
| Modelo legado | preservado | `qtcm.project.yaml` continua a ser gerado e lido pelo build engine existente. |
| Templates Gradle | implementado | Cada novo template gera `settings.gradle.kts`, build raiz, `app/build.gradle.kts`, `gradle.properties`, Manifest, tema e, quando necessário, `CMakeLists.txt`. |
| Linguagens | fechado | `ProjectModel.Language` aceita somente C, C++, Java e Kotlin. |
| Toolchains | existente, a validar | A base contém instaladores Termux/Clang, JDK Android, packaging, NDK e Kotlin; probes Android ainda exigem aparelho/emulador. |

## Próximas fases, sem alegar conclusão prematura

1. Consolidar o provisionamento por capacidades do projeto, com manifesto de artefactos, hashes, staging, ativação atómica e rollback.
2. Fazer os templates Gradle compilarem em AGP real no aparelho/emulador, incluindo recursos, manifest merge, CMake e runtime C++.
3. Implementar probes reais para Clang, JDK, AAPT2, D8, apksigner, Kotlin e NDK.
4. Adicionar deteção de projetos existentes por Gradle/Manifest/CMake e checklist de downloads sem instalar ferramentas não usadas.
5. Evoluir editor, agente contextual e IUI nativa tipada somente depois dos gates de build e QA.

## Gate de validação

O sandbox desta execução não possui um JDK 17 AArch64 compatível, portanto `./gradlew test` não pode ser usado aqui como prova de compilação. A validação obrigatória permanece: CI, emulador/aparelho Android ARM64, instalação limpa, retoma de downloads, rollback, assinatura e execução dos APKs. Uma execução verde de CI não substitui os testes de dispositivo.

