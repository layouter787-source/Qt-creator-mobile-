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
