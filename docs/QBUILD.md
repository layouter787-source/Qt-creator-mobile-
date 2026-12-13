# QBuild: motor leve de compilacao do QT Creator Mobile

## Objetivo

QBuild sera o motor nativo do QT Creator Mobile para construir projetos Android no aparelho sem carregar uma distribuicao Gradle, executar scripts Groovy/Kotlin ou manter um Gradle daemon residente.

A cadeia reutiliza ferramentas Android reais ja provisionadas pela IDE:

1. compiladores Java e Kotlin;
2. Clang/LLD e sysroot do NDK para C/C++;
3. AAPT2 para compilar e ligar recursos Android e manifestos;
4. D8 para converter bytecode Java/Kotlin em DEX;
5. empacotamento ZIP/APK e assinatura com apksigner.

Isto nao e uma implementacao do Gradle e nao promete compatibilidade com todos os plugins Gradle. O formato QBuild descreve explicitamente o grafo que a IDE sabe construir.

## Manifesto inicial

A raiz do workspace pode conter `qtcm.build.yaml`:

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

Tipos de modulo suportados pelo schema inicial:

- `android-app`: modulo que produz o APK;
- `android-library`: biblioteca Android com manifest/resources;
- `java-library`: biblioteca JVM/Java/Kotlin;
- `native-library`: biblioteca C/C++.

Scopes iniciais: `api`, `implementation`, `compileOnly` e `runtimeOnly`. Versoes Maven devem ser fixas; intervalos e aliases dinamicos sao recusados para permitir builds reproduziveis.

## Seguranca e determinismo

O manifesto e lido com SnakeYAML SafeConstructor; nenhum script do projeto e executado. Caminhos de modulos e dependencias locais sao verificados contra a raiz canonica do workspace. Referencias a modulos inexistentes, coordenadas Maven invalidas, IDs duplicados e ciclos no grafo sao erros explicitos.

## Compatibilidade e limites

- O pipeline antigo baseado em `qtcm.project.yaml` permanece como fallback e nao e substituido.
- QBuild ainda nao executa `settings.gradle`, `build.gradle`, plugins nem scripts de build. A importacao de projetos Gradle tera de converter apenas construcoes conhecidas para o manifesto QBuild e mostrar qualquer funcionalidade nao suportada.
- Esta primeira etapa implementa o modelo declarativo e o planeamento do grafo de modulos. Ainda nao e a cadeia completa de producao de APK multimodulo.
- As etapas seguintes implementarao resolver Maven transitivo, leitura de AAR, classpaths por modulo, merge de manifests/recursos, compilacao, DEX, empacotamento, assinatura e cache incremental.
