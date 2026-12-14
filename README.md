# AMATCH Studio Code

IDE Android multifuncional para desenvolvimento de software. Integra editor de código, terminal Linux, toolchains nativas, projetos C/C++, Java e Kotlin, motor próprio de build Android, importação de projetos Gradle e agentes de IA.

## Estado do aplicativo

- Setup obrigatório de C/C++, JDK e ferramentas Android com progresso.
- Tela de projetos locais com modelos C++ NativeActivity, Kotlin Views e Java Views.
- Arquivo `qtcm.project.yaml` criado para cada projeto.
- Explorador dos arquivos do projeto e editor de texto com salvamento local, desfazer/refazer e localizar/substituir.
- Build no dispositivo pelo QBuild: compilação Java/Kotlin/C/C++, dependências Maven com versões fixas, módulos locais, JAR/AAR, manifesto, recursos, assets, bibliotecas nativas e APK assinado.
- Importação de projetos Android Gradle a partir de ZIP, convertendo uma configuração estática suportada para QBuild e preservando os scripts originais.
- Instalação do APK gerado a partir do app.
- Tela de toolchains com instalação opcional de Kotlin + Jetpack Compose + Material 3.
- Motor de compilação e empacotamento real no módulo `:build-engine`.

O QBuild já possui um pipeline multi-módulo para um módulo Android application por APK, bibliotecas Android/Java, dependências Maven transitivas, JAR/AAR, merge de manifestos e recursos, AAPT2, D8, NDK, assets e assinatura. O toolchain instalado neste momento contém Android Platform API 34 e impõe minSdk mínimo 26. Os projetos ficam em `files/projects` no armazenamento privado do app. O importador recebe ZIP pelo seletor Android; exportação por armazenamento partilhado ainda não está implementada. A assinatura debug serve para instalar e testar, não para publicar na Play Store.

Veja `docs/BRANDING.md` para a identidade do produto e `docs/ARCHITECTURE.md` para arquitetura e estado dos módulos.

## Compilar o app Android

```sh
./gradlew :app:assembleDebug
```

O APK debug fica em `app/build/outputs/apk/debug/app-debug.apk`.


## Limites atuais

O AMATCH Studio Code não executa scripts Gradle recebidos de projetos importados. O importador converte somente um subconjunto estático: settings.gradle(.kts) com módulos declarados, plugins Android application/library e java-library, source roots convencionais, configurações Android com valores inteiros, dependências Maven de versão fixa, dependências de projeto e files() locais para JAR/AAR. O importador rejeita configurações que não consegue traduzir com segurança, em vez de fingir que as importou.

Ainda não há compatibilidade geral com Gradle: plugins de terceiros, Version Catalogs, BOMs, flavors, buildTypes personalizados, sourceSets personalizados, CMake/ExternalNativeBuild, KAPT/KSP, geração de código, targets múltiplos, depurador e execução de tarefas Gradle arbitrárias continuam fora do suporte. A importação não equivale a um build Gradle completo e os scripts originais são preservados para uso no Android Studio. O AMATCH Studio Code ainda está em desenvolvimento e não equivale ao Android Studio, Qt Creator ou VS Code.

## Agente de IA

O painel de IA inclui planeamento de tarefas, skills em `SKILL.md`, leitura/pesquisa do workspace, propostas de escrita com aprovação, compilação Debug/Release pelo motor da IDE, pesquisa Web pela OpenAI Responses API, transcrição de voz gravada no próprio app e renderização de componentes Intelligent UI (cartões, tabelas, checklists, gráficos e avisos).

A pesquisa Web e a transcrição exigem uma chave OpenAI válida. A voz atual é gravação e transcrição, não conversa Realtime contínua. A geração de PDF é local e exige aprovação antes de criar/substituir o ficheiro. Consulte `docs/AI_AGENT_AND_INTELLIGENT_UI.md` para o funcionamento, ferramentas e limitações.
