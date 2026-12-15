# QBuild: motor leve de compilação do AMATCH STUDIO CODE

## Objetivo

QBuild é o motor declarativo que está a ser desenvolvido para construir projetos Android no aparelho sem carregar uma distribuição Gradle, executar scripts Groovy/Kotlin ou manter um Gradle daemon residente.

QBuild não é uma implementação do Gradle e não promete compatibilidade com todos os plugins Gradle. O formato próprio descreve explicitamente o grafo que a IDE consegue construir.

## Manifesto inicial

A raiz do workspace contém `amatch.build.yaml`. Workspaces antigos com `qtcm.build.yaml` continuam legíveis; ao editar e guardar, o IDE grava o nome AMATCH:


```yaml
schemaVersion: 1
name: Loja Modular
modules:
  - id: core
    path: core
    type: java-library
    dependencies:
      - maven: org.jetbrains.kotlin:kotlin-stdlib:2.2.21
        scope: api

  - id: app
    path: app
    type: android-app
    namespace: com.example.store
    minSdk: 26
    dependencies:
      - project: core
        scope: implementation
      - maven: androidx.core:core-ktx:1.15.0
        scope: implementation
      - file: libs/local-helper.aar
        scope: implementation
```

Tipos de módulo: `android-app`, `android-library`, `java-library` e `native-library`.

Scopes: `api`, `implementation`, `compileOnly` e `runtimeOnly`. As versões Maven têm de ser fixas; ranges e versões dinâmicas são recusados.

## Implementado na branch de desenvolvimento

- Modelo de workspace e validação do manifesto YAML com SnakeYAML SafeConstructor.
- Validação de paths canónicos contra traversal, symlink escape e dependências locais fora do workspace.
- Planeamento topológico, dependências transitivas, deduplicação e deteção de ciclos.
- Resolução Maven transitiva com parent POMs, properties, dependencyManagement e BOM importado.
- Mediação determinística de conflitos por proximidade (BFS), scopes compile/runtime/provided, optional e exclusions.
- Classpaths separados para compilação e runtime. As dependências `api` propagam-se ao consumidor; `implementation` fica privada ao módulo; `compileOnly` não vai para runtime; `runtimeOnly` não entra na compilação.
- Cache local de POMs e artefactos Maven, reutilizando o downloader HTTP existente.
- Extração AAR preservando classes.jar, libs/*.jar, res/, assets/, jni/, AndroidManifest.xml e regras consumer/ProGuard, com limites de tamanho e paths seguros.
- Resolução de JAR/AAR locais e Maven por módulo; classpaths são preparados individualmente para cada módulo.
- Scanner das pastas convencionais `src/main/java`, `src/main/kotlin`, `src/main/c`, `src/main/cpp`, `src/main/res`, `src/main/assets` e `src/main/AndroidManifest.xml`.
- Compilação JVM por ordem de dependências, Kotlin primeiro com stubs Java e javac depois, permitindo referências cruzadas Java/Kotlin.
- Cache incremental JVM por fingerprint do conteúdo das fontes, classpaths e configuração do toolchain; falhas não são registadas como builds válidos.
- Compilação C/C++ por módulo com Clang e link LLD para uma biblioteca compartilhada Android por módulo, verificando que os objetos e o `.so` foram realmente produzidos.
- Fachada backend `QBuildEngine` que liga leitura do manifesto, planeamento, resolução de dependências e compilação JVM; a etapa nativa pode ser chamada em seguida.

## Estado atual do build multimódulo

O `ProjectBuilder` encaminha projetos com `amatch.build.yaml` para `QBuildProjectBuilder`. O fluxo atual valida o grafo, resolve módulos/dependências, compila Java/Kotlin e C/C++, mescla os manifestos e recursos suportados, gera DEX, empacota recursos/assets/bibliotecas, assina o APK Release quando necessário e verifica o resultado. O pipeline simples `amatch.project.yaml` continua disponível para projetos sem manifesto QBuild.

Ainda não é compatibilidade geral com Gradle. O workspace exige exatamente um módulo `android-app` por APK; as diretivas `tools:` de merge não são suportadas; flavors, plugins e scripts Gradle arbitrários não são executados. Faltam validação end-to-end em projetos multimódulo representativos, builds incrementais completos para recursos/DEX/APK, checksums remotos e repositórios Maven personalizados. A importação de projetos Gradle deve apresentar diagnósticos explícitos quando encontrar funcionalidades não suportadas.

O resolvedor usa Google Maven e Maven Central como repositórios predefinidos. Não executa scripts de projetos nem plugins Gradle.

## Segurança e determinismo

O manifesto é lido com SafeConstructor; nenhum script do projeto é executado. POMs são analisados com entidades externas/DOCTYPE desativados e limite de tamanho. Os caminhos locais e entradas relevantes dos AAR são validados antes da leitura/escrita. A política de versões seleciona deterministicamente a dependência encontrada mais perto do módulo que inicia a resolução.

## Compatibilidade

O pipeline `amatch.project.yaml` permanece como fallback para os templates simples. QBuild é selecionado explicitamente quando o workspace contém `amatch.build.yaml`; a cobertura e os limites acima devem permanecer visíveis até os builds multimódulo reais passarem em CI e em aparelhos.
