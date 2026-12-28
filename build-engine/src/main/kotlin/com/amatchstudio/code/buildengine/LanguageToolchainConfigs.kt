package com.amatchstudio.code.buildengine

/** Configuracao do JDK on-device usado para iniciar o compilador Java. */
data class JavaToolchainConfig(
    val javaPath: String,
    val androidJarPath: String? = null,
    val classOutputDir: String? = null,
    val projectSources: List<String> = emptyList(),
    val classpathJars: List<String> = emptyList(),
)

/**
 * Configuracao do compilador Kotlin on-device.
 * O compilador e iniciado por java + kotlin-preloader.jar + kotlin-compiler.jar;
 * o script shell bin/kotlinc nao e executado.
 */
data class KotlinToolchainConfig(
    val javaPath: String,
    val kotlinHome: String,
    val classpathJars: List<String> = emptyList(),
    /** Jars passados ao compilador com -Xplugin (Compose, serialization, parcelize). */
    val compilerPlugins: List<String> = emptyList(),
    val classOutputDir: String? = null,
    val projectSources: List<String> = emptyList(),
    val javaSourceStubs: List<String> = emptyList(),
    val moduleName: String? = null,
    val friendPaths: List<String> = emptyList(),
)
