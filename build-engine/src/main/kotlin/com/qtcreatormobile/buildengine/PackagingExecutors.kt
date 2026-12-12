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
import java.util.zip.ZipInputStream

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
        val logs = mutableListOf<String>()
        val compiledResources = mutableListOf<String>()
        val resourceDir = config.resourcesDir?.let(::File)
        if (resourceDir != null && resourceDir.isDirectory && resourceDir.walkTopDown().any { it.isFile }) {
            val intermediateRoot = File(File(outputApkPath).parentFile ?: workingDir, "aapt2-resources")
            val archive = File(intermediateRoot, "compiled-resources.zip")
            val flatDirectory = File(intermediateRoot, "flat")
            intermediateRoot.mkdirs()
            archive.delete()
            val compileCommand = Aapt2CompileCommandBuilder.build(config.aapt2Path, resourceDir.absolutePath, archive.absolutePath)
            val compileResult = processRunner.run(compileCommand, workingDir)
            logs += "[aapt2 compile] " + if (compileResult.succeeded) compileResult.stdout else compileResult.stderr
            if (!compileResult.succeeded) {
                return PackagingStepResult(false, logs.joinToString("\n"))
            }
            try {
                compiledResources += extractCompiledResources(archive, flatDirectory).map { it.absolutePath }
            } catch (failure: Exception) {
                return PackagingStepResult(false, logs.joinToString("\n") + "\nFalha ao extrair recursos AAPT2: " + failure.message)
            }
            if (compiledResources.isEmpty()) {
                return PackagingStepResult(false, logs.joinToString("\n") + "\nO AAPT2 não produziu nenhum ficheiro .flat.")
            }
        }
        val command = Aapt2LinkCommandBuilder.build(manifestPath, outputApkPath, config, compiledResources)
        val result = processRunner.run(command, workingDir)
        logs += "[aapt2 link] " + if (result.succeeded) result.stdout else result.stderr
        return PackagingStepResult(result.succeeded, logs.joinToString("\n"))
    }

    private fun extractCompiledResources(archive: File, destination: File): List<File> {
        require(archive.isFile) { "O arquivo de recursos compilados não foi criado." }
        destination.deleteRecursively()
        destination.mkdirs()
        val canonicalRoot = destination.canonicalFile.toPath()
        ZipInputStream(archive.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val output = File(destination, entry.name).canonicalFile
                require(output.toPath().startsWith(canonicalRoot)) { "Entrada ZIP fora da pasta de recursos: ${entry.name}" }
                if (entry.isDirectory) {
                    output.mkdirs()
                } else {
                    output.parentFile?.mkdirs()
                    output.outputStream().buffered().use { input.copyTo(it) }
                }
                input.closeEntry()
            }
        }
        return destination.walkTopDown().filter { it.isFile && it.extension == "flat" }.sortedBy { it.absolutePath }.toList()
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
 * Signs in-process with apksig. This avoids starting a second JVM for the signing stage,
 * which on some Android/Termux JDK builds fails with "Pointer tag ... was truncated".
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
        if (config.minSdkVersion < 1) return PackagingStepResult(false, "Minimum SDK inválido.")

        val temporary = File(input.parentFile ?: workingDir, input.nameWithoutExtension + ".signed.tmp.apk")
        temporary.delete()
        return try {
            val keyStore = loadKeyStore(keyStoreFile)
            val key = keyStore.getKey(config.keyAlias, config.keyPassword.toCharArray()) as? PrivateKey
                ?: error("A entrada '${config.keyAlias}' não contém uma chave privada.")
            val chain = keyStore.getCertificateChain(config.keyAlias)
                ?.map { it as? X509Certificate ?: error("Certificado X.509 inválido no keystore.") }
                ?: error("A cadeia de certificados do alias '${config.keyAlias}' está vazia.")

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
                "A assinatura foi criada, mas a verificação falhou: ${verification.errors.joinToString("; ")}"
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
            "Não foi possível abrir o keystore como ${candidates.joinToString("/")}: ${lastFailure?.message}",
            lastFailure,
        )
    }
}
