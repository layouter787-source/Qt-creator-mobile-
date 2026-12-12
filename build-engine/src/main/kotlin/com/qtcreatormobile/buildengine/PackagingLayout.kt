package com.qtcreatormobile.buildengine

/**
 * Onde as ferramentas de empacotamento Android ficam no armazenamento do app
 * (dentro de `toolchain/packaging/`). d8 e apksigner sao jars Java; o JDK
 * fica no subdiretorio `java`. A chave de debug e gerada em processo Java.
 */
object PackagingLayout {
    const val SUBDIR = "packaging"

    const val AAPT2_BINARY = "bin/aapt2"
    const val D8_JAR = "lib/d8.jar"
    const val APKSIGNER_JAR = "lib/apksigner.jar"
    const val ANDROID_JAR = "android-36.jar"
    fun androidJarName(apiLevel: Int): String = "android-$apiLevel.jar"
    const val DEBUG_KEYSTORE = "debug.keystore"

    /** Caminhos relativos a raiz do JDK instalado (subdiretorio `java`). */
    const val JAVA_BINARY = "bin/java"
    const val KEYTOOL_BINARY = "bin/keytool"
}
