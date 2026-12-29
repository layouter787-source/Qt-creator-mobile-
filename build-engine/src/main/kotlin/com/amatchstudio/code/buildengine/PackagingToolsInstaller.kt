package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.AndroidSdkLevels
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/**
 * Instala o que o Packaging precisa do repositorio oficial do Android (menos o JDK, que fica em
 * [JdkInstaller], e o `aapt2` nativo, que vem do Termux via [Aapt2TermuxInstaller]):
 * `d8.jar`/`apksigner.jar` (de dentro do build-tools) e `android.jar` (da plataforma).
 * Tudo cai no mesmo `installRootDir` (`toolchain/packaging`).
 */
class PackagingToolsInstaller(
    private val platformApiLevel: Int = AndroidSdkLevels.COMPILE_SDK,
    private val repositoryResolver: AndroidRepositoryResolver = AndroidRepositoryResolver(),
    private val downloader: Downloader = HttpDownloader(),
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
    private val r8Sha256: String = R8_SHA256,
) : ToolchainInstaller {

    companion object {
        private const val PROGRESS_STEPS = 10_000L
        const val TOOL_ID = "android-jar"

        /** O D8 do build-tools é mais antigo do que o Kotlin incluído e não lê os metadados dele. Este lê. */
        private const val R8_VERSION = "9.6.3"
        internal const val R8_URL = "https://dl.google.com/dl/android/maven2/com/android/tools/r8/$R8_VERSION/r8-$R8_VERSION.jar"
        private const val R8_SHA256 = "1b6a1ae2e088c7821256c71e1e5df7b0d0b1e4ed397bede779bfe116754895ac"
        const val VERSION = "api-${AndroidSdkLevels.COMPILE_SDK}-r8-$R8_VERSION"

        /** Há `android.jar` instalado e é o da plataforma que esta versão da app usa. */
        fun isCurrent(installRootDir: File): Boolean =
            File(installRootDir, PackagingLayout.ANDROID_JAR).isFile && InstallManifestStore.read(installRootDir, TOOL_ID)?.version == VERSION
    }

    override fun install(installRootDir: File) {
        stageListener.onStageChanged(ToolchainStage.DOWNLOADING)

        val downloads = listOf(
            repositoryResolver.resolveLatestBuildToolsUrl() to FilteredZipExtractor.buildToolsJarsOnly(),
            repositoryResolver.resolvePlatformUrl(platformApiLevel) to FilteredZipExtractor.platformAndroidJarOnly(),
            R8_URL to null,
        )
        val fractions = FloatArray(downloads.size)
        fun report(index: Int, fraction: Float) = synchronized(fractions) {
            fractions[index] = fraction.coerceIn(0f, 1f)
            progressListener.onProgress(DownloadProgress((fractions.sum() / fractions.size * PROGRESS_STEPS).toLong(), PROGRESS_STEPS))
        }

        val pool = Executors.newFixedThreadPool(downloads.size)
        try {
            downloads.mapIndexed { index, (url, extractor) ->
                pool.submit {
                    if (extractor == null) downloadR8(installRootDir) { report(index, it.fraction) }
                    else downloadAndExtract(url, extractor, installRootDir) { report(index, it.fraction) }
                    report(index, 1f)
                }
            }.forEach { task ->
                try {
                    task.get()
                } catch (failure: ExecutionException) {
                    throw failure.cause ?: failure
                }
            }
        } finally {
            pool.shutdownNow()
        }
        // Só agora: o build-tools também traz um d8.jar, e acabava por cima deste.
        val r8 = r8File(installRootDir)
        r8.copyTo(File(installRootDir, PackagingLayout.D8_JAR), overwrite = true)
        r8.delete()
        File(r8.path + ".source").delete()
    }

    private fun r8File(installRootDir: File) = File(installRootDir.parentFile ?: installRootDir, "packaging-r8.tmp")

    private fun downloadR8(installRootDir: File, listener: DownloadProgressListener) {
        val file = r8File(installRootDir)
        downloader.download(R8_URL, file, listener)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != r8Sha256) {
            file.delete()
            throw BuildEngineException("O D8 descarregado não corresponde ao publicado pelo Google. Tenta outra vez.")
        }
    }

    private fun downloadAndExtract(url: String, extractor: ArchiveExtractor, installRootDir: File, listener: DownloadProgressListener) {
        val stableKey = url.hashCode().toUInt().toString(16)
        val tempFile = File(installRootDir.parentFile ?: installRootDir, "packaging-$stableKey.tmp")
        // Se falhar, a transferência fica no disco para continuar na próxima tentativa.
        downloader.download(url, tempFile, listener)
        extractor.extract(tempFile, installRootDir)
        tempFile.delete()
        File(tempFile.path + ".source").delete()
    }
}

/**
 * Instala o OpenJDK 25 do repositório Termux, compilado nativamente para Android/Bionic.
 * O instalador de pacotes também instala as dependências e corrige o prefixo ELF para
 * um alias exclusivo do JDK, sem interferir no prefixo utilizado pelo Clang.
 *
 * O pacote Termux atual inclui o runtime Android e a correção para ponteiros marcados.
 */
class JdkInstaller(
    private val prefixAlias: String,
    private val downloader: Downloader = HttpDownloader(),
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
    private val packageInstallerFactory: ((String) -> ToolchainInstaller)? = null,
) : ToolchainInstaller {

    override fun install(installRootDir: File) {
        val installer = packageInstallerFactory?.invoke(PackagingLayout.OPENJDK_PACKAGE)
            ?: TermuxToolchainInstaller(
                rootPackage = PackagingLayout.OPENJDK_PACKAGE,
                downloader = downloader,
                prefixAlias = prefixAlias,
                progressListener = progressListener,
                stageListener = stageListener,
            )
        installer.install(installRootDir)

        val required = listOf(
            PackagingLayout.JAVA_BINARY,
            PackagingLayout.JAVAC_BINARY,
            PackagingLayout.KEYTOOL_BINARY,
            PackagingLayout.JVM_LIBRARY,
        )
        val missing = required.filterNot { File(installRootDir, it).isFile }
        if (missing.isNotEmpty()) {
            throw BuildEngineException(
                "A instalação do OpenJDK Android ficou incompleta. Faltam: ${missing.joinToString()}."
            )
        }
    }
}
