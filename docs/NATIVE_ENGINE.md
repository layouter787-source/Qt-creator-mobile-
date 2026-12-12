# Núcleo nativo C++

O primeiro módulo nativo é compilado como a biblioteca Android `libqtcm_engine.so`.

## Estrutura

- `app/src/main/cpp/include/qtcm/Document.h`: API C++ independente de Android.
- `app/src/main/cpp/src/Document.cpp`: estado e operações básicas do documento.
- `app/src/main/cpp/src/JniBridge.cpp`: adaptador JNI.
- `app/src/main/java/com/qtcreatormobile/app/ide/NativeDocument.kt`: wrapper Kotlin com gestão explícita do ciclo de vida.

## Contrato atual

- Criar e destruir documentos nativos.
- Definir e ler texto.
- Contar linhas.
- Consultar estado modificado e marcar como guardado.

A implementação é intencionalmente pequena. O editor Sora continua responsável pela edição visual nesta primeira etapa. A integração de buffers, undo/redo e operações de texto será feita em etapas posteriores, com testes para evitar regressões.

## Compilação

O módulo Android usa CMake e Android NDK através de `externalNativeBuild`. A biblioteca é compilada para as ABIs configuradas no Gradle.
