# QBuild: motor leve de compilação do QT Creator Mobile

## Objetivo

QBuild é o motor declarativo que está a ser desenvolvido para construir projetos Android no aparelho sem carregar uma distribuição Gradle, executar scripts Groovy/Kotlin ou manter um Gradle daemon residente.

A cadeia pretende reutilizar as ferramentas Android já provisionadas pela IDE:

1. compiladores Java e Kotlin;
2. Clang/LLD e sysroot do NDK para C/C++;
3. AAPT2 para compilar e ligar recursos Android e manifestos;
4. D8 para converter bytecode Java/Kotlin em DEX;
5. empacotamento ZIP/APK e assinatura.

QBuild não é uma implementação do Gradle e não promete compatibilidade com todos os plugins Gradle. O formato próprio descreve explicitamente o grafo que a IDE consegue construir.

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

Tipos de módulo do schema atual:

- `android-app`: módulo que produz o APK;
- `android-library`: biblioteca Android com manifest/resources;
- `java-library`: biblioteca JVM/Java;
- `native-library`: biblioteca C/C++.

Scopes: `api`, `implementation`, `compileOnly` e `runtimeOnly`. As versões Maven devem ser fixas; intervalos e aliases dinâmicos são recusados para permitir builds reproduzíveis.

## Implementado na branch de desenvolvimento

- Modelo de workspace e validação do manifesto YAML com parser seguro.
- Verificação de caminhos relativos contra traversal e saída da raiz do workspace.
- Planeamento topológico de módulos, dependências transitivas, deduplicação e deteção de ciclos.
- Resolução Maven transitiva por POM, com propriedades, parent POM, dependencyManagement e importação de BOM.
- Tratamento de dependências compile/runtime, exclusões e optional; conflitos de versão resolvidos deterministicamente por proximidade (BFS).
- Cache local por coordenada Maven. O downloader HTTP existente continua responsável por retries, retoma e escrita concorrente segura.
- Extração AAR preservando classes.jar, libs/*.jar, res/, assets/, jni/, AndroidManifest.xml e regras ProGuard/consumer, com validação dos caminhos e limites de tamanho.
- Preparação de dependências externas por módulo, com classpaths de compilação e runtime, JAR/AAR locais e relatório de conflitos.

## O que ainda NÃO está concluído

A infraestrutura acima ainda não significa que a IDE já produza APKs de workspaces QBuild multimódulo.

Ainda falta:
- integrar o loader QBuild e o resolvedor no fluxo da interface e no ProjectBuilder;
- compilar cada módulo pela ordem do plano e criar os artefactos intermédios das bibliotecas de projeto;
- aplicar corretamente a visibilidade `api`/ `implementation` entre módulos;
- merge de manifests Android, incluindo regras de prioridade e conflitos;
- merge/compilação dos recursos AAR e do módulo app por AAPT2;
- incorporar assets e bibliotecas JNI com validação de ABI;
- D8 com todos os outputs e classpaths corretos;
- empacotar, assinar e verificar o APK multimódulo;
- cache incremental por inputs/outputs, checksums e invalidação;
- importar projetos Gradle conhecidos e apresentar diagnóstico de funcionalidades não suportadas.

O resolvedor atual usa Google Maven e Maven Central como repositórios predefinidos. Repositórios personalizados declarados no manifesto ainda não estão implementados. A política de conflitos atual escolhe a primeira versão encontrada no nível mais próximo; a compatibilidade completa com a mediação Maven ainda precisa de testes adicionais.

## Segurança e determinismo

O manifesto é lido com SnakeYAML SafeConstructor; nenhum script do projeto é executado. POMs são analisados com entidades externas/DOCTYPE desativados e limite de tamanho. Os caminhos locais e as entradas relevantes dos AAR são validados antes da leitura/escrita.

## Compatibilidade

O pipeline antigo baseado em `qtcm.project.yaml` permanece intacto como fallback. Os templates simples já confirmados pelo utilizador continuam a usar esse caminho. QBuild só deverá tornar-se o caminho de build padrão depois de passar os testes reais de projetos Android multimódulo, incluindo Debug e Release assinados.
