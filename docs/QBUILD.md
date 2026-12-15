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

## Limites atuais — ainda não é build APK multimódulo completo

A fundação, o resolvedor e as fases de compilação acima já existem, mas o backend ainda não está ligado ao fluxo principal `ProjectBuilder` da interface e não produz APKs QBuild.

Ainda falta:
- integrar a seleção/importação de workspace QBuild na interface e no `ProjectBuilder`;
- merge Android de manifests (incluindo prioridades, conflitos e regras tools:node/tools:replace);
- merge de recursos AAR/módulos e compilação/link final por AAPT2;
- ligar corretamente módulos C/C++ dependentes, incluir bibliotecas JNI de AAR e escolher ABIs;
- converter classes de todos os módulos em DEX com D8 e incluir os recursos/assets no APK;
- empacotar, assinar e verificar o APK multimódulo;
- propagar corretamente configurações completas de build variants e opções de compilação;
- completar a cache incremental de outputs nativos, recursos, DEX e APK;
- verificar checksums remotos quando publicados e suportar repositórios Maven personalizados declarados no workspace;
- importar projetos Gradle conhecidos e apresentar diagnóstico claro das funcionalidades não suportadas.

O resolvedor usa Google Maven e Maven Central como repositórios predefinidos. Não executa scripts de projetos nem plugins Gradle.

## Segurança e determinismo

O manifesto é lido com SafeConstructor; nenhum script do projeto é executado. POMs são analisados com entidades externas/DOCTYPE desativados e limite de tamanho. Os caminhos locais e entradas relevantes dos AAR são validados antes da leitura/escrita. A política de versões seleciona deterministicamente a dependência encontrada mais perto do módulo que inicia a resolução.

## Compatibilidade

O pipeline antigo baseado em `amatch.project.yaml` permanece intacto como fallback. Os templates simples já confirmados pelo utilizador continuam a usar esse caminho. QBuild só deverá tornar-se o caminho de build padrão depois de testes reais de projetos Android multimódulo, incluindo Debug e Release assinados, passarem em CI e em aparelhos.
