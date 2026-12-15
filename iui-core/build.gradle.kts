plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Nucleo PURO (sem Android) do Intelligent UI: linguagem de marcacao (QDL), expressoes seguras,
// catalogo de componentes e runtime de estado local. Fica num modulo JVM proprio para ser testado
// pela CI (:build-engine:test depende de :iui-core:test) e usado pelo renderer Compose do app.
dependencies {
    testImplementation("org.jetbrains.kotlin:kotlin-test")
}

kotlin {
    jvmToolchain(17)
}
