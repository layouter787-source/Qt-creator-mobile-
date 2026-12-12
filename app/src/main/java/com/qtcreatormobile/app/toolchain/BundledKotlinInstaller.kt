package com.qtcreatormobile.app.toolchain

import android.content.Context
import com.qtcreatormobile.buildengine.ArchiveExtractors
import com.qtcreatormobile.buildengine.BuildEngineException
import com.qtcreatormobile.buildengine.DirectoryFlattener
import com.qtcreatormobile.buildengine.DownloadProgress
import com.qtcreatormobile.buildengine.DownloadProgressListener
import com.qtcreatormobile.buildengine.Downloader
import com.qtcreatormobile.buildengine.HttpDownloader
import com.qtcreatormobile.buildengine.KotlinInstaller
import com.qtcreatormobile.buildengine.MavenArtifactDownloader
import com.qtcreatormobile.buildengine.ToolchainInstaller
import com.qtcreatormobile.buildengine.ToolchainStage
import com.qtcreatormobile.buildengine.ToolchainStageListener
import java.io.File
import java.security.MessageDigest

/** Kotlin/JVM compiler bundled in the APK; Compose libraries are installed only when used. */
class BundledKotlinInstaller(
    private val context: Context,
    private val downloader: Downloader = HttpDownloader(),
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
    private val includeComposeDependencies: Boolean = false,
) : ToolchainInstaller {

    override fun install(installRootDir: File) {
        installRootDir.mkdirs()
        val compiler = File(installRootDir, "bin/kotlinc")
        val compilerJar = File(installRootDir, "lib/kotlin-compiler.jar")
        val stdlibJar = File(installRootDir, "lib/kotlin-stdlib.jar")
        if (!compiler.isFile || !compilerJar.isFile || !stdlibJar.isFile) {
            stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
            val archive = File(installRootDir.parentFile ?: installRootDir, ASSET_FILE)
            try {
                context.assets.open(ASSET_PATH).use { input ->
                    archive.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                if (!sha256(archive).equals(SHA256, ignoreCase = true)) {
                    throw BuildEngineException("O Kotlin integrado falhou na verificacao SHA-256.")
                }
                stageListener.onStageChanged(ToolchainStage.EXTRACTING)
                ArchiveExtractors.forUrl(ASSET_FILE).extract(archive, installRootDir)
                DirectoryFlattener.flattenSingleRoot(installRootDir)
                if (!compiler.isFile || !compilerJar.isFile || !stdlibJar.isFile) {
                    throw BuildEngineException("O pacote Kotlin integrado esta incompleto.")
                }
                compiler.setExecutable(true)
                val libs = File(installRootDir, "compose-libs").apply { mkdirs() }
                val stdlib = File(libs, "kotlin-stdlib-" + KOTLIN_VERSION + ".jar")
                if (!stdlib.isFile || stdlib.length() == 0L) stdlibJar.copyTo(stdlib, overwrite = true)
            } finally {
                archive.delete()
            }
        }
        KotlinInstaller(
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
            progressListener = progressListener,
            stageListener = stageListener,
            includeComposeDependencies = includeComposeDependencies,
        ).install(installRootDir)
        progressListener.onProgress(DownloadProgress(1, 1))
        stageListener.onStageChanged(ToolchainStage.DONE)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val KOTLIN_VERSION = "2.5.0"
        const val ASSET_PATH = "toolchains/kotlin-compiler-2.5.0.zip"
        const val ASSET_FILE = "kotlin-compiler-2.5.0.zip"
        const val SHA256 = "eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27"
    }
}
