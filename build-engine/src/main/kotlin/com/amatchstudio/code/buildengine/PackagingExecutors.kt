package com.amatchstudio.code.buildengine

import com.android.apksig.ApkSigner as AndroidApkSigner
import com.android.apksig.ApkVerifier
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class PackagingStepResult(
    val succeeded: Boolean,
    val log: String,
    val status: String = if (succeeded) "RECOMPILED" else "FAILED",
    val durationMs: Long = 0L,
)

interface Aapt2Linker {
    fun link(manifestPath: String, outputApkPath: String): PackagingStepResult
}

interface Dexer {
    fun dex(classFilePaths: List<String>, outputDir: String): PackagingStepResult
}

interface ApkSigner {
    fun sign(apkPath: String): PackagingStepResult
}

/** Gera o APK base (recursos + manifesto compilados) via `aapt2 link` de verdade. */
class Aapt2LinkExecutor(
    private val config: Aapt2Config,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
    private val compiledResourcesZipPath: String? = null,
    private val javaOutputDirectory: String? = null,
    private val customPackage: String? = null,
    private val extraPackages: List<String> = emptyList(),
) : Aapt2Linker {
    override fun link(manifestPath: String, outputApkPath: String): PackagingStepResult {
        val output = File(outputApkPath).let { if (it.isAbsolute) it else File(workingDir, it.path) }.canonicalFile
        output.parentFile?.mkdirs()
        javaOutputDirectory?.let { File(it).mkdirs() }
        val command = Aapt2LinkCommandBuilder.build(
            manifestPath,
            output.absolutePath,
            config,
            compiledResourcesZipPath,
            javaOutputDirectory,
            customPackage,
            extraPackages,
        )
        val manifest = File(manifestPath).let { if (it.isAbsolute) it else File(workingDir, it.path) }
        val inputs = listOf(manifest, File(config.androidJarPath), File(config.aapt2Path)) +
            listOfNotNull(compiledResourcesZipPath?.let { path ->
                val file = File(path)
                if (file.isAbsolute) file else File(workingDir, path)
            })
        val cache = QBuildCompileCache(File(workingDir, ".amatch/build-cache"))
        val fingerprint = cache.fingerprint(
            signature = listOf("aapt2-link-v3", customPackage.orEmpty()) + command + listOf(javaOutputDirectory.orEmpty()),
            inputFiles = inputs,
        )
        val cacheKey = "aapt2-link:${javaOutputDirectory ?: "package"}:${output.absolutePath}"
        val generatedJava = javaOutputDirectory?.let(::File)
        if (generatedJava != null && cache.isTaskUpToDate(cacheKey, fingerprint, listOf(generatedJava))) {
            return PackagingStepResult(true, "R.java e classes de recursos sem alterações; saída AAPT2 reutilizada.", "UP-TO-DATE")
        }
        val cachedBase = File(workingDir, ".amatch/aapt2-cache/${cacheKey.hashCode().toUInt()}.apk")
        if (javaOutputDirectory == null && cache.isTaskUpToDate(cacheKey, fingerprint, listOf(cachedBase))) {
            cachedBase.copyTo(output, overwrite = true)
            return PackagingStepResult(true, "APK base AAPT2 restaurado do cache; manifesto e recursos sem alterações.", "FROM-CACHE")
        }
        val destination = if (javaOutputDirectory == null) cachedBase else output
        destination.parentFile?.mkdirs()
        if (generatedJava != null) generatedJava.deleteRecursively()
        val temporary = File(destination.parentFile, destination.name + ".tmp")
        temporary.delete()
        val cachedCommand = command.toMutableList().apply {
            val outputIndex = indexOf(output.absolutePath)
            if (outputIndex >= 0) this[outputIndex] = temporary.absolutePath
        }
        val started = System.nanoTime()
        val result = processRunner.run(cachedCommand, workingDir)
        val succeeded = result.succeeded && temporary.isFile && temporary.length() > 0L
        val log = when {
            !result.succeeded -> result.stderr
            !temporary.isFile || temporary.length() == 0L -> "AAPT2 terminou sem produzir o APK base esperado. ${result.stderr}"
            else -> result.stdout
        }
        if (succeeded) {
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (javaOutputDirectory == null) {
                cache.markTaskSuccessful(cacheKey, fingerprint, listOf(cachedBase))
                cachedBase.copyTo(output, overwrite = true)
            } else {
                cache.markTaskSuccessful(cacheKey, fingerprint, listOf(generatedJava!!))
            }
        } else {
            temporary.delete()
        }
        return PackagingStepResult(
            succeeded, log, if (succeeded) "RECOMPILED" else "FAILED",
            (System.nanoTime() - started) / 1_000_000,
        )
    }
}

/** Converte .class em classes.dex via `d8` de verdade (rodado como `java -cp d8.jar ...`). */
class D8Executor(
    private val config: D8Config,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : Dexer {
    companion object {
        /** `classes.dex`, `classes2.dex`, ... pela ordem em que o Android os lê. */
        fun outputs(directory: File): List<File> = directory.listFiles { file -> file.extension == "dex" }.orEmpty()
            .sortedBy { it.nameWithoutExtension.removePrefix("classes").toIntOrNull() ?: 1 }
    }

    override fun dex(classFilePaths: List<String>, outputDir: String): PackagingStepResult = dex(classFilePaths, outputDir, emptyList())

    /** [classpath] são bibliotecas usadas pelas classes mas convertidas à parte. */
    fun dex(classFilePaths: List<String>, outputDir: String, classpath: List<File>): PackagingStepResult {
        val destination = File(outputDir).let { if (it.isAbsolute) it else File(workingDir, it.path) }.canonicalFile
        destination.parentFile?.mkdirs()
        val inputs = classFilePaths.map { path ->
            val file = File(path)
            if (file.isAbsolute) file else File(workingDir, path)
        } + listOfNotNull(config.d8JarPath, config.androidJarPath).map(::File) + classpath
        val command = D8CommandBuilder.build(classFilePaths, destination.absolutePath, config, classpath.map { it.absolutePath })
        val cache = QBuildCompileCache(File(workingDir, ".amatch/build-cache"))
        val fingerprint = cache.fingerprint(
            signature = listOf("d8-v2", config.javaPath, config.minApi?.toString().orEmpty()) + command,
            inputFiles = inputs + File(config.javaPath),
        )
        val cacheKey = "d8:${destination.absolutePath}"
        val primaryDex = File(destination, "classes.dex")
        if (cache.isTaskUpToDate(cacheKey, fingerprint, listOf(destination))) {
            return PackagingStepResult(true, "Classes e runtime sem alterações; DEX reutilizado.", "UP-TO-DATE")
        }
        destination.deleteRecursively()
        destination.mkdirs()
        val started = System.nanoTime()
        val result = processRunner.run(command, workingDir)
        val diagnostics = listOf(result.stdout, result.stderr).filter { it.isNotBlank() }.joinToString("\n").trim()
        if (!result.succeeded) {
            return PackagingStepResult(false, diagnostics.ifBlank { "D8 terminou com código de erro." }, "FAILED", (System.nanoTime() - started) / 1_000_000)
        }
        if (!primaryDex.isFile || primaryDex.length() == 0L) {
            return PackagingStepResult(
                false,
                "D8 terminou sem erro, mas não produziu classes.dex em ${destination.path}. $diagnostics".trim(),
                "FAILED",
                (System.nanoTime() - started) / 1_000_000,
            )
        }
        cache.markTaskSuccessful(cacheKey, fingerprint, listOf(destination))
        // O D8 ainda não lê os metadados do Kotlin mais novo e avisa por cada classe; o DEX não é afetado.
        val useful = diagnostics.lines().filterNot {
            it.isBlank() || it.startsWith("Info:") || it.startsWith("\tat ") || "parsing kotlin metadata" in it
        }.joinToString("\n")
        return PackagingStepResult(true, useful.ifBlank { "${outputs(destination).size} DEX gerado(s)." }, "RECOMPILED", (System.nanoTime() - started) / 1_000_000)
    }
}

/**
 * Assina o APK EM PROCESSO com apksig e verifica a assinatura antes de substituir o arquivo.
 * Não executa keytool/apksigner nem inicia uma JVM filha para tratar a chave ou assinar o pacote.
 *
 * O [processRunner] é mantido no construtor por compatibilidade e não é usado neste executor.
 * A CI valida a assinatura no JVM; a validação final do comportamento no ART exige teste no aparelho.
 */
class ApkSignerExecutor(
    private val config: ApkSignerConfig,
    @Suppress("unused") private val processRunner: ProcessRunner,
    private val workingDir: File,
) : ApkSigner {
    override fun sign(apkPath: String): PackagingStepResult {
        val input = File(apkPath)
        if (!input.isFile) return PackagingStepResult(false, "APK para assinatura não encontrado: ${input.path}")
        val keyStoreFile = File(config.keystorePath)
        if (!keyStoreFile.isFile) return PackagingStepResult(false, "Keystore não encontrado: ${keyStoreFile.path}")
        if (config.minSdkVersion < 1) return PackagingStepResult(false, "minSdk inválido: ${config.minSdkVersion}")

        val temporary = File(input.absoluteFile.parentFile ?: workingDir, input.nameWithoutExtension + ".signed.tmp.apk")
        temporary.delete()
        var phase = "validar o APK e o keystore"
        return try {
            val validation = KeystoreCrypto.validate(
                keyStoreFile.toPath(), config.keystorePassword, config.keyPassword,
            )
            check(validation.valid) {
                validation.error ?: "O keystore não contém uma chave privada utilizável."
            }

            phase = "abrir a chave de assinatura"
            val material = KeystoreCrypto.signingMaterial(
                keyStoreFile.toPath(), config.keystorePassword, config.keyAlias, config.keyPassword,
            ) ?: error("Alias '${config.keyAlias}' não encontrado ou senha da chave incorreta.")
            check(material.certificateChain.isNotEmpty()) {
                "A chave '${config.keyAlias}' não possui certificado X.509."
            }

            phase = "assinar com apksig em processo"
            val signerConfig = AndroidApkSigner.SignerConfig.Builder(
                material.alias, material.privateKey, material.certificateChain,
            ).build()
            AndroidApkSigner.Builder(listOf(signerConfig))
                .setInputApk(input)
                .setOutputApk(temporary)
                .setMinSdkVersion(config.minSdkVersion)
                .setV1SigningEnabled(config.minSdkVersion < 24)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                // Apksig alinha entries descomprimidas e bibliotecas nativas antes de assinar.
                .setAlignmentPreserved(false)
                .build()
                .sign()

            phase = "verificar a assinatura gerada"
            val verification = ApkVerifier.Builder(temporary)
                .setMinCheckedPlatformVersion(config.minSdkVersion)
                .build()
                .verify()
            check(verification.isVerified) {
                "A assinatura foi criada, mas a verificação falhou: ${verification.errors.joinToString("; ")}"
            }

            phase = "publicar o APK assinado"
            Files.move(temporary.toPath(), input.toPath(), StandardCopyOption.REPLACE_EXISTING)
            PackagingStepResult(true, "APK assinado, alinhado e verificado (" + listOfNotNull(
                "v1".takeIf { verification.isVerifiedUsingV1Scheme }, "v2".takeIf { verification.isVerifiedUsingV2Scheme }, "v3".takeIf { verification.isVerifiedUsingV3Scheme },
            ).joinToString(" + ") + "). Certificado SHA-256 " + KeystoreCrypto.fingerprint("SHA-256", material.certificateChain.first().encoded))
        } catch (error: Throwable) {
            temporary.delete()
            PackagingStepResult(false, "Falha ao ${phase}: ${error.message ?: error.javaClass.simpleName}")
        }
    }
}
