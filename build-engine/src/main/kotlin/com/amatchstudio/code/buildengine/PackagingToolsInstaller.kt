package com.amatchstudio.code.buildengine

import java.io.File

/**
 * Instala o que o Packaging precisa do repositorio oficial do Android (menos o JDK, que fica em
 * [JdkInstaller], e o `aapt2` nativo, que vem do Termux via [Aapt2TermuxInstaller]):
 * `d8.jar`/`apksigner.jar` (de dentro do build-tools) e `android.jar` (da plataforma).
 * Tudo cai no mesmo `installRootDir` (`toolchain/packaging`).
 */
class PackagingToolsInstaller(
    private val platformApiLevel: Int = 34,
    private val repositoryResolver: AndroidRepositoryResolver = AndroidRepositoryResolver(),
    private val downloader: Downloader = HttpDownloader(),
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
) : ToolchainInstaller {

    override fun install(installRootDir: File) {
        stageListener.onStageChanged(ToolchainStage.DOWNLOADING)

        val steps = listOf<Pair<String, () -> Unit>>(
            "build-tools" to {
                downloadAndExtract(repositoryResolver.resolveLatestBuildToolsUrl(), FilteredZipExtractor.buildToolsJarsOnly(), installRootDir)
            },
            "platform" to {
                downloadAndExtract(repositoryResolver.resolvePlatformUrl(platformApiLevel), FilteredZipExtractor.platformAndroidJarOnly(), installRootDir)
            },
        )

        steps.forEachIndexed { index, (_, action) ->
            action()
            progressListener.onProgress(DownloadProgress((index + 1).toLong(), steps.size.toLong()))
        }
    }

    private fun downloadAndExtract(url: String, extractor: ArchiveExtractor, installRootDir: File) {
        val stableKey = url.hashCode().toUInt().toString(16)
        val tempFile = File(installRootDir.parentFile ?: installRootDir, "packaging-$stableKey.tmp")
        var extracted = false
        try {
            downloader.download(url, tempFile, DownloadProgressListener {})
            extractor.extract(tempFile, installRootDir)
            extracted = true
        } finally {
            if (extracted) tempFile.delete()
        }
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
