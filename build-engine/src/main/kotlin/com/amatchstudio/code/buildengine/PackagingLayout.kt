package com.amatchstudio.code.buildengine

/**
 * Onde as ferramentas de empacotamento Android ficam no armazenamento do app
 * (dentro de `toolchain/packaging/`). d8 e apksigner sao jars Java; java e
 * keytool vem do JDK (subdiretorio `java`).
 */
object PackagingLayout {
    const val SUBDIR = "packaging"

    const val AAPT2_BINARY = "bin/aapt2"
    const val D8_JAR = "lib/d8.jar"
    const val APKSIGNER_JAR = "lib/apksigner.jar"
    const val ANDROID_JAR = "android.jar"
    const val DEBUG_KEYSTORE = "debug.keystore"

    /** OpenJDK Android/Bionic fornecido pelo repositório Termux para arm64. */
    const val OPENJDK_PACKAGE = "openjdk-25"
    const val OPENJDK_VERSION = "25.0.5.1"

    /** Caminhos relativos ao subdiretório privado toolchain/java. */
    const val JAVA_BINARY = "usr/lib/jvm/java-25-openjdk/bin/java"
    const val JAVAC_BINARY = "usr/lib/jvm/java-25-openjdk/bin/javac"
    const val KEYTOOL_BINARY = "usr/lib/jvm/java-25-openjdk/bin/keytool"
    const val JVM_LIBRARY = "usr/lib/jvm/java-25-openjdk/lib/server/libjvm.so"
}
