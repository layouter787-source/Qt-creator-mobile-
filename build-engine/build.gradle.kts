plugins {
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    // api (nao implementation): quem depende de :build-engine (ex.: :app)
    // precisa enxergar tipos de :project-model, como Language, diretamente.
    api(project(":project-model"))
    // Parsing minimo da resposta JSON da API de releases do GitHub
    // (GitHubReleaseResolver) - biblioteca pequena e amplamente usada.
    implementation("org.json:json:20240303")
    // Extracao de pacotes .deb do Termux (formato ar + tar.xz) e tarballs de
    // JDK/ferramentas - bibliotecas reais e amplamente usadas, nao
    // reimplementamos parsing de arquivo binario.
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")
    // Certificados X.509 gerados em processo Java; elimina a dependencia do keytool nativo no Android.
    // (versoes iguais as da branch codex/amatch-creator-development, onde resolvem na CI)
    implementation("org.bouncycastle:bcpkix-jdk18on:1.87")
    // Assinatura de APK em processo (apksig) em vez de iniciar outra JVM com o apksigner.jar.
    implementation("com.android.tools.build:apksig:9.5.1")
    testImplementation("org.jetbrains.kotlin:kotlin-test")
}

kotlin {
    jvmToolchain(17)
}

tasks.withType<Test>().configureEach {
    // Mostra a mensagem completa das falhas no log da CI (sem precisar abrir o relatorio HTML).
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}

// Compila e executa, no host Linux, testes dos nucleos C++ PTY e documental em app/src/main/cpp.
// Os modelos nao dependem de JNI; a tarefa cobre transporte/backpressure, edicoes UTF-16,
// transacoes, undo/redo e pesquisa, e fica ligada a ':build-engine:test' na CI existente.
// Sem g++ ou fora do Linux a tarefa e simplesmente ignorada.
val ptyCoreHostTest by tasks.registering(Exec::class) {
    group = "verification"
    description = "Compila e roda os testes do nucleo C++ do PTY no host Linux."
    val cppDir = rootProject.file("app/src/main/cpp")
    val outputDir = layout.buildDirectory.dir("pty-host-test").get().asFile
    inputs.files(fileTree(cppDir) {
        include(
            "pty_core.h", "pty_core.cpp", "pty_core_test.cpp", "pty_stall_child.cpp",
            "editor_core.h", "editor_core.cpp", "editor_core_test.cpp", "highlighter.h", "highlighter.cpp",
            "terminal_core.h", "terminal_core.cpp", "terminal_core_test.cpp", "terminal_width.h",
        )
    })
    outputs.dir(outputDir)
    workingDir = cppDir
    commandLine(
        "bash", "-c",
        "set -euo pipefail; mkdir -p '${outputDir.absolutePath}'; " +
            "g++ -std=c++20 -O1 -Wall -Wextra -pthread pty_core.cpp pty_core_test.cpp -o '${outputDir.absolutePath}/pty_core_test'; " +
            "g++ -std=c++20 -O1 -Wall -Wextra -pthread pty_stall_child.cpp -o '${outputDir.absolutePath}/pty_stall_child'; " +
            "g++ -std=c++20 -O1 -g -fsanitize=address,undefined -D_GLIBCXX_ASSERTIONS -Wall -Wextra -Werror editor_core.cpp highlighter.cpp terminal_core.cpp editor_core_test.cpp -o '${outputDir.absolutePath}/editor_core_test'; " +
            "g++ -std=c++20 -O1 -g -fsanitize=address,undefined -D_GLIBCXX_ASSERTIONS -Wall -Wextra -Werror terminal_core.cpp terminal_core_test.cpp -o '${outputDir.absolutePath}/terminal_core_test'; " +
            "test -x '${outputDir.absolutePath}/pty_stall_child'; " +
            "timeout 60 '${outputDir.absolutePath}/terminal_core_test'; " +
            "timeout 180 '${outputDir.absolutePath}/pty_core_test'; " +
            "timeout 120 '${outputDir.absolutePath}/editor_core_test' 20",
    )
    onlyIf {
        System.getProperty("os.name").lowercase().contains("linux") &&
            runCatching { ProcessBuilder("sh", "-c", "command -v g++ >/dev/null 2>&1").start().waitFor() == 0 }
                .getOrDefault(false)
    }
}

// A CI roda ':build-engine:test'; os modulos puros :iui-core (Intelligent UI) e :ai-client
// (Deep Search, provedores) entram por aqui.
tasks.named("test") {
    dependsOn(ptyCoreHostTest, ":iui-core:test", ":ai-client:test")
}
