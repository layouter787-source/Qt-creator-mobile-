# Handoff — Incremental Build do AMATCH Studio Code

Data: 2026-12-19  
Repositório: `layouter787-source/Qt-creator-mobile-`  
Branch de trabalho: `codex/claude-code-android-runtime`  
Remote GitHub: `github`  
Diretório local: `/data/data/com.termux/files/home/AMATCHStudioWork`

## Pedido original

Implementar incremental build real no motor AMATCH: hashes persistentes; dependências entre fontes e módulos; Gradle/Kotlin/Java/C/C++; preservar artefactos válidos; invalidar ao mudar dependências/configuração/SDK/toolchain; nunca executar `clean` automaticamente; manter APK correto; mostrar ficheiros recompilados/reutilizados, tarefas atualizadas, invalidações, progresso e duração. Cobrir no GitHub primeira compilação, Java/Kotlin/C++/header, dependência, configuração Gradle e build sem alterações.

**Restrição explícita do utilizador:** não executar testes, builds ou compilações no Termux. Validação deve acontecer no GitHub Actions. O utilizador pediu este handoff porque está com cerca de 3% do limite; a próxima sessão deve ler este ficheiro antes de retomar.

## Estado publicado no GitHub

O commit `67e258f feat(build): add persistent incremental compilation` já está publicado no branch acima. Ele introduziu o primeiro conjunto de cache persistente, tracking C/C++, cache de empacotamento/APK, configurações incrementais Gradle e workflow de testes. O remote `origin` é um espelho local antigo e mostra divergência; publicar no remote **`github`**, cujo branch estava alinhado com `67e258f`.

Workflow criado em `.github/workflows/incremental-build-tests.yml`; executa `:project-model:test :build-engine:test` no GitHub Actions com Java 17 e Gradle 8.13. Não foi possível consultar o resultado pela ferramenta web. O commit seguinte deve disparar nova execução. Não afirmar que os testes passaram até ver o resultado no GitHub.

## Trabalho local ainda não publicado

Há mudanças não commitadas nesta sessão. A intenção delas é completar compilação granular Java/Kotlin no QBuild:

- `build-engine/src/main/kotlin/com/amatchstudio/code/buildengine/JvmIncrementalCompilation.kt` — estado persistente por fonte, fingerprints, grafo conservador de dependências Java/Kotlin, mapeamento de `.class` para `SourceFile`, transação para restaurar outputs no erro.
- `build-engine/src/main/kotlin/com/amatchstudio/code/buildengine/QBuildJvmModuleCompiler.kt` — envia ao compilador apenas fontes dirty e consumidores transitivos; mantém classes existentes; separa outputs Kotlin incrementais por grupo e `-module-name` para preservar os `.kotlin_module`; usa friend paths; invalida por config/classpath/toolchain e verifica hashes dos outputs.
- `build-engine/src/main/kotlin/com/amatchstudio/code/buildengine/QBuildCompileCache.kt` — método de integridade de outputs sem comparar fingerprint de inputs.
- `build-engine/src/main/kotlin/com/amatchstudio/code/buildengine/LanguageToolchainConfigs.kt` e `LanguageCompileCommandBuilders.kt` — opções de module name/friend paths Kotlin.
- `build-engine/src/test/kotlin/com/amatchstudio/code/buildengine/QBuildJvmModuleCompilerTest.kt` — casos novos para recompilar somente arquivos Java/Kotlin afetados e invalidar com alteração de configuração Gradle.

Também foi criado este próprio handoff. Foi executado apenas `git diff --check` (sem build/teste); não houve teste nem compilação no Termux.

## Próximas ações obrigatórias

1. Ler `git status --short --branch` e `git diff` antes de editar; as alterações acima ainda podem ter erros de compilação. **Não rodar Gradle, testes, Kotlin, Java ou C++ localmente no Termux.**
2. Revisar e corrigir estaticamente o Kotlin novo. Em particular verificar os fluxos de backup/rollback, o estado serializado, a associação das classes a `SourceFile`, os argumentos `-module-name` e `-Xfriend-paths`, as classes em subdiretórios Kotlin e os caminhos de classpath do D8/Javac/Kotlinc.
3. Acrescentar proteção de caminhos ao ler outputs do state (só aceitar `.class` dentro do diretório de classes do módulo) antes de qualquer movimento/remoção.
4. Confirmar a cobertura dos requisitos e completar testes. Os testes atuais usam `RecordingRunner`; eles verificam seleção de fontes, mas **não provam que o Kotlin 2.5 real resolve top-level declarations/metadados de vários grupos nem que o APK final contém as classes atualizadas**. Acrescentar cobertura real no GitHub se viável, sem executar localmente.
5. O caminho legado `LanguageTaskExecutors.kt` ainda agrupa Java/Kotlin e recompila o grupo inteiro quando uma fonte muda. Avaliar e implementar granularidade também nesse caminho (`ProjectBuilder` usa QBuild apenas quando existe `BuildWorkspace`; projetos sem esse arquivo usam o executor legado). Gradle gerado já recebe `kotlin.incremental=true`, build cache e configuration cache.
6. O fingerprint de módulos dependentes QBuild inclui conteúdo inteiro do classpath do módulo, portanto ainda pode recompilar consumidores quando só mudou implementação interna de uma classe. Se possível, adicionar fingerprint de ABI para evitar isso e cobrir dependências entre módulos. O tracking de fontes atual é lexical/conservador, não um parser semântico completo; reforçar casos de import alias, Kotlin string templates, wildcard imports e remoção/renomeação de classes.
7. Rever C/C++ e etapas APK contra os oito cenários pedidos, sem adicionar `clean`. Os testes C/C++/cache/APK iniciais estão no commit publicado `67e258f`.
8. Commitar e publicar as alterações finais para `github` no mesmo branch, o que aciona Actions. Usar o status do GitHub como validação; não usar `origin` local para publicar. Informar ao utilizador claramente se o workflow falhar ou ainda estiver pendente.

## Restrições de comunicação

Responder em português. O utilizador corrigiu explicitamente: “é no github” e “eu disse para nao testar nada aqui no termux”. Não perguntar de novo onde validar e não iniciar processos de build/teste no Termux. Trabalhar no branch GitHub e só reportar sucesso depois da evidência do Actions.

## Continuação ChatGPT — 2026-12-19

Foram publicados diretamente neste branch os commits:

- `8c4fcae fix(build): confine persisted JVM outputs to module classes`
  - O estado persistente agora valida os caminhos de outputs `.class` e diretórios de output contra o diretório canónico `<outputRoot>/<moduleId>/classes`.
  - Caminhos com traversal ou symlinks que escapem da pasta do módulo são recusados.
  - A leitura de estado inválido falha de forma segura (cache miss); a gravação de estado inválido é recusada.
- `4fbfb60 test(build): reject incremental state paths outside module outputs`
  - Teste cobre gravação/leitura de um estado válido e rejeição de output externo ao módulo.

Validação: nenhum build/teste local foi executado. Foi consultado o endpoint de workflows para o commit `4fbfb604d2267e9fc32f26c1608ff1a17c9aa2ef`; não retornou execuções associadas (nem push nem pull_request). Portanto, CI ainda não está confirmado.

Próximos passos: continuar revisão estática; acrescentar testes de estado corrompido e casos de dependência Kotlin; avaliar incrementalidade do executor legado e fingerprint de ABI. Só declarar validação após consultar uma execução real do GitHub Actions.

- `7079e45 test(build): reject symlink escapes in incremental state`
  - Amplia o teste anterior para recusar também um symlink dentro de `classes/` que aponta para um `.class` externo.
