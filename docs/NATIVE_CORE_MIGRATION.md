# AMATCH Studio Code — migração para C++ modular

Data de início: 16 de dezembro de 2026

## Alvo arquitetural

O produto terá o domínio e os motores implementados em C++20. Kotlin ficará limitado à interface Android e a adaptadores finos para APIs que existem no Android Runtime. A separação será incremental, com cada módulo a ter contrato, testes e dependências explícitas.

| Módulo | Responsabilidade final | Estado |
|---|---|---|
| `:native-core` | Biblioteca Android JNI e ligação entre módulos C++ | Criado |
| `workspace` | Caminhos seguros, operações de ficheiros, snapshots e recuperação | Validador inicial em C++; operações ainda migradas parcialmente |
| `project` | Modelo de projeto, targets, manifestos e validação | Tipos e validação inicial em C++; parser YAML legado ainda em Kotlin |
| `build` | Grafo de tarefas, cache incremental, invalidação e scheduler | Planeador DAG em C++; pipeline completo ainda legado |
| `process-runtime` | Execução de processos, ambiente, sinais, streaming e cancelamento | A criar; PTY existente permanece isolado na app |
| `toolchains` | Instalação, verificação, versões, paths e dependências de toolchains | Legado Kotlin, migração por etapas |
| `compiler-kotlin-java` | Integração com K2/kotlinc e javac, classpath, interop e diagnósticos | Legado Kotlin; ainda não migrado |
| `android-packaging` | Manifest, recursos, AAPT2, D8, APK/AAB e assinatura | Legado Kotlin; ainda não migrado |
| `editor-core` | Lexer, tokens, incremental parsing, símbolos e diagnósticos | Legado Kotlin; ainda não migrado |
| `agent-core` | Orquestração de agentes, ferramentas, planos, eventos e políticas | Legado Kotlin; ainda não migrado |
| `:app` | Compose UI, lifecycle, permissões, SAF, Keystore e integrações Android | Mantém a apresentação e os adaptadores |

## Regras de desenho

1. Um módulo não acede a detalhes internos de outro módulo; comunica apenas pelas suas APIs públicas.
2. O núcleo não depende de Jetpack Compose, Activity ou classes Android de UI.
3. O código C++ comum pode ser testado no host sem emulador ou dispositivo.
4. O JNI fica fino: conversão de dados, chamadas e tradução de erros; não contém regras de negócio.
5. Kotlin não deve duplicar validação de domínio. Enquanto uma migração não estiver concluída, o código legado fica identificado e coberto por testes.
6. A distribuição do compilador Kotlin continua a usar a implementação oficial compatível; o C++ orquestra a execução do compilador, não pretende reimplementar a linguagem Kotlin.
7. A migração não apaga o caminho legado antes de testes equivalentes e integração Android confirmarem paridade.

## Fase 1 entregue no repositório

- `:native-core` incluído no Gradle e dependência da app.
- CMake modular com bibliotecas estáticas separadas para workspace, project e build graph.
- JNI library `amatch_core` e facade Kotlin `NativeCore`.
- Validador de caminhos nativo usado em operações de mover/copiar do workspace.
- Testes C++ host para contenção de caminhos, symlinks, regras de projeto e ciclos do grafo.
- CI executa CMake build + CTest antes da compilação Android.

## Fases seguintes

1. Concluir operações de workspace em C++ (create/read/write/list/search/copy/move/delete-to-trash) e manter aprovações do utilizador na UI.
2. Migrar modelo e parser do projeto para C++ sem perder compatibilidade dos ficheiros existentes.
3. Migrar o executor de processos e toolchain manager, incluindo streaming, timeouts, cancelamento e ambiente Android.
4. Ligar o build graph ao pipeline real e migrar compilação Kotlin/Java, NDK e packaging para módulos separados.
5. Migrar lexer/editor core e sistema de diagnósticos.
6. Migrar o ciclo de agentes/Intelligent UI para o domínio C++, preservando a apresentação declarativa no Android e as aprovações explícitas.
7. Só remover os módulos Kotlin de domínio quando as suites de testes e os builds em ARM64/Android estiverem verdes.

## Critérios de conclusão

A reconstrução só será considerada concluída quando os módulos de domínio estiverem efetivamente em C++, as chamadas da UI passarem pelas APIs nativas, os testes host e Android estiverem verdes, e os fluxos reais C/C++, Kotlin, Java, projetos mistos, Gradle/Manifest, terminal e agentes forem verificados no dispositivo. Criar apenas a biblioteca JNI ou compilar o APK não satisfaz este critério.
