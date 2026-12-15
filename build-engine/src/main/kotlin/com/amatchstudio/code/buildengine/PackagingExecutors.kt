package com.amatchstudio.code.buildengine

import com.android.apksig.ApkSigner as AndroidApkSigner
import com.android.apksig.ApkVerifier
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class PackagingStepResult(
    val succeeded: Boolean,
    val log: String,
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
) : Aapt2Linker {
    override fun link(manifestPath: String, outputApkPath: String): PackagingStepResult {
        File(outputApkPath).parentFile?.mkdirs()
        javaOutputDirectory?.let { File(it).mkdirs() }
        val command = Aapt2LinkCommandBuilder.build(
            manifestPath,
            outputApkPath,
            config,
            compiledResourcesZipPath,
            javaOutputDirectory,
            customPackage,
        )
        val result = processRunner.run(command, workingDir)
        return PackagingStepResult(result.succeeded, if (result.succeeded) result.stdout else result.stderr)
    }
}

/** Converte .class em classes.dex via `d8` de verdade (rodado como `java -cp d8.jar ...`). */
class D8Executor(
    private val config: D8Config,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : Dexer {
    override fun dex(classFilePaths: List<String>, outputDir: String): PackagingStepResult {
        File(outputDir).mkdirs()
        val command = D8CommandBuilder.build(classFilePaths, outputDir, config)
        val result = processRunner.run(command, workingDir)
        val diagnostics = listOf(result.stdout, result.stderr).filter { it.isNotBlank() }.joinToString("\n").trim()
        if (!result.succeeded) {
            return PackagingStepResult(false, diagnostics.ifBlank { "D8 terminou com código de erro." })
        }
        val primaryDex = File(outputDir, "classes.dex")
        if (!primaryDex.isFile || primaryDex.length() == 0L) {
            return PackagingStepResult(
                false,
                "D8 terminou sem erro, mas não produziu classes.dex em $outputDir. $diagnostics".trim(),
            )
        }
        return PackagingStepResult(true, diagnostics.ifBlank { "classes.dex gerado." })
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
        if (!input.isFile) return PackagingStepResult(false, "APK para assinatura nao encontrado: ${input.path}")
        val keyStoreFile = File(config.keystorePath)
        if (!keyStoreFile.isFile) return PackagingStepResult(false, "Keystore nao encontrado: ${keyStoreFile.path}")
        if (config.minSdkVersion < 1) return PackagingStepResult(false, "minSdk invalido: ${config.minSdkVersion}")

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
            PackagingStepResult(true, "APK assinado, alinhado e verificado com apksig em processo.")
        } catch (error: Throwable) {
            temporary.delete()
            PackagingStepResult(false, "Falha ao ${phase}: ${error.message ?: error.javaClass.simpleName}")
        }
    }
}
