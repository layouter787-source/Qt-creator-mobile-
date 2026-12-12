package com.qtcreatormobile.buildengine

/** Monta o comando `aapt2 link`: gera o APK base (recursos + AndroidManifest.xml compilados). */
object Aapt2LinkCommandBuilder {

    fun build(
        manifestPath: String,
        outputApkPath: String,
        config: Aapt2Config,
    ): List<String> = listOf(
        config.aapt2Path,
        "link",
        "-I", config.androidJarPath,
        "--manifest", manifestPath,
        "-o", outputApkPath,
    )
}

/** Monta o comando que roda o d8 via JVM: `java -cp d8.jar com.android.tools.r8.D8 ...`. */
object D8CommandBuilder {

    fun build(
        classFilePaths: List<String>,
        outputDir: String,
        config: D8Config,
    ): List<String> {
        require(classFilePaths.isNotEmpty()) { "Nenhum arquivo .class fornecido para o d8." }
        require(config.androidJarPath.isNotBlank()) { "O D8 precisa do android.jar via --lib." }
        require(config.minApi > 0) { "O min API do D8 deve ser maior que zero." }

        return buildList {
            add(config.javaPath)
            add("-cp")
            add(config.d8JarPath)
            add("com.android.tools.r8.D8")
            add("--min-api")
            add(config.minApi.toString())
            add("--lib")
            add(config.androidJarPath)
            add("--output")
            add(outputDir)
            addAll(classFilePaths)
        }
    }
}

/** Monta o comando que roda o apksigner via JVM: `java -jar apksigner.jar sign ...`. */
object ApkSignerCommandBuilder {

    fun build(apkPath: String, config: ApkSignerConfig): List<String> = buildList {
        add(config.javaPath)
        addAll(listOf("-jar", config.apksignerJarPath, "sign"))
        addAll(listOf("--ks", config.keystorePath))
        config.keystoreType?.let { addAll(listOf("--ks-type", it)) }
        addAll(listOf("--ks-pass", "pass:${config.keystorePassword}"))
        addAll(listOf("--ks-key-alias", config.keyAlias))
        addAll(listOf("--key-pass", "pass:${config.keyPassword}"))
        add(apkPath)
    }
}
