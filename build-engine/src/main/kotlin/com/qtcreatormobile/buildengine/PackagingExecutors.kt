package com.qtcreatormobile.buildengine

import com.android.apksig.ApkSigner as AndroidApkSigner
import com.android.apksig.ApkVerifier
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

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
) : Aapt2Linker {
    override fun link(manifestPath: String, outputApkPath: String): PackagingStepResult {
        File(outputApkPath).parentFile?.mkdirs()
        val command = Aapt2LinkCommandBuilder.build(manifestPath, outputApkPath, config)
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
        return PackagingStepResult(result.succeeded, if (result.succeeded) result.stdout else result.stderr)
    }
}

/**
 * Assina o APK EM PROCESSO com apksig e verifica a assinatura antes de substituir o arquivo.
 * Evita iniciar uma segunda JVM so para assinar, o que em alguns JDKs para Android falha com
 * "Pointer tag ... was truncated" (tagged pointers). Origem: adaptado da branch
 * codex/amatch-creator-development.
 *
 * O [processRunner] e mantido na assinatura por compatibilidade e nao e usado.
 * NAO verificado em aparelho: o comportamento de apksig em ART real depende do aparelho.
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
        return try {
            val keyStore = loadKeyStore(keyStoreFile)
            val key = keyStore.getKey(config.keyAlias, config.keyPassword.toCharArray()) as? PrivateKey
                ?: error("A entrada '${config.keyAlias}' nao contem uma chave privada.")
            val chain = keyStore.getCertificateChain(config.keyAlias)
                ?.map { it as? X509Certificate ?: error("Certificado X.509 invalido no keystore.") }
                ?: error("A cadeia de certificados do alias '${config.keyAlias}' esta vazia.")

            val signerConfig = AndroidApkSigner.SignerConfig.Builder(config.keyAlias, key, chain).build()
            AndroidApkSigner.Builder(listOf(signerConfig))
                .setInputApk(input)
                .setOutputApk(temporary)
                .setMinSdkVersion(config.minSdkVersion)
                .build()
                .sign()

            val verification = ApkVerifier.Builder(temporary)
                .setMinCheckedPlatformVersion(config.minSdkVersion)
                .build()
                .verify()
            check(verification.isVerified) {
                "A assinatura foi criada, mas a verificacao falhou: ${verification.errors.joinToString("; ")}"
            }

            Files.move(temporary.toPath(), input.toPath(), StandardCopyOption.REPLACE_EXISTING)
            PackagingStepResult(true, "APK assinado e verificado em processo.")
        } catch (error: Throwable) {
            temporary.delete()
            PackagingStepResult(false, "Falha ao assinar APK: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun loadKeyStore(file: File): KeyStore {
        val requested = config.keystoreType?.takeIf { it.isNotBlank() }
        val candidates = listOfNotNull(requested, "PKCS12", "JKS").distinct()
        var lastFailure: Throwable? = null
        for (type in candidates) {
            try {
                val store = KeyStore.getInstance(type)
                FileInputStream(file).use { store.load(it, config.keystorePassword.toCharArray()) }
                return store
            } catch (failure: Throwable) {
                lastFailure = failure
            }
        }
        throw IllegalArgumentException(
            "Nao foi possivel abrir o keystore como ${candidates.joinToString("/")}: ${lastFailure?.message}",
            lastFailure,
        )
    }
}
