package com.qtcreatormobile.buildengine

/** Compiles an Android res/ tree into an archive of AAPT2 .flat resources. */
object Aapt2CompileCommandBuilder {
    fun build(aapt2Path: String, resourcesDir: String, outputDirectory: String): List<String> {
        require(resourcesDir.isNotBlank()) { "O diretório res/ não foi definido." }
        require(outputDirectory.isNotBlank()) { "O diretório de saída dos recursos compilados não foi definido." }
        return listOf(aapt2Path, "compile", "--dir", resourcesDir, "-o", outputDirectory)
    }
}

/** Monta o comando `aapt2 link`: gera o APK base (recursos + AndroidManifest.xml compilados). */
object Aapt2LinkCommandBuilder {

    fun build(
        manifestPath: String,
        outputApkPath: String,
        config: Aapt2Config,
        compiledResourceFiles: List<String> = emptyList(),
    ): List<String> {
        require(config.minSdkVersion > 0) { "minSdk inválido para o AAPT2." }
        require(config.targetSdkVersion >= config.minSdkVersion) { "targetSdk não pode ser inferior ao minSdk." }
        return buildList {
            add(config.aapt2Path)
            add("link")
            add("-I"); add(config.androidJarPath)
            add("--manifest"); add(manifestPath)
            add("--min-sdk-version"); add(config.minSdkVersion.toString())
            add("--target-sdk-version"); add(config.targetSdkVersion.toString())
            compiledResourceFiles.forEach { file -> add("-R"); add(file) }
            add("-o"); add(outputApkPath)
        }
    }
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
