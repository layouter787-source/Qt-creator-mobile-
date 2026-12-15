package com.amatchstudio.code.buildengine

import java.io.File

interface ToolchainInstaller {
    fun install(installRootDir: File)
}

/**
 * Provisiona um toolchain e valida todos os ficheiros obrigatorios.
 * Um launcher ou artefacto principal presente nao mascara uma instalacao parcial.
 */
class CachingToolchainProvisioner(
    private val expectedBinaryPath: String,
    private val installRootDir: File,
    private val installer: ToolchainInstaller,
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
    private val manifest: ManifestSpec? = null,
) {
    fun ensureAvailable() {
        val binaryFile = File(expectedBinaryPath)
        val missingRequiredFiles = manifest?.requiredFiles.orEmpty().any { relative ->
            !File(installRootDir, relative).isFile
        }
        var needsInstall = !binaryFile.isFile || missingRequiredFiles
        var manifestMissing = false

        if (manifest != null) {
            when (InstallManifestStore.verify(installRootDir, manifest.toolId)) {
                is ManifestVerification.Ok -> Unit
                is ManifestVerification.Missing -> manifestMissing = true
                is ManifestVerification.Invalid -> {
                    InstallManifestStore.invalidate(installRootDir, manifest.toolId)
                    needsInstall = true
                }
            }
        }

        if (needsInstall) {
            installRootDir.mkdirs()
            installer.install(installRootDir)
        }

        stageListener.onStageChanged(ToolchainStage.INTEGRATING)

        if (!binaryFile.isFile) {
            throw BuildEngineException(
                "Instalacao do toolchain terminou mas o ficheiro principal nao foi encontrado em: $expectedBinaryPath"
            )
        }
        val stillMissing = manifest?.requiredFiles.orEmpty().filterNot { File(installRootDir, it).isFile }
        if (stillMissing.isNotEmpty()) {
            throw BuildEngineException(
                "Instalacao do toolchain ficou incompleta. Ficheiros obrigatorios ausentes: ${stillMissing.joinToString()}."
            )
        }

        if (manifest != null && (needsInstall || manifestMissing)) {
            InstallManifestStore.write(installRootDir, manifest)
        }
        stageListener.onStageChanged(ToolchainStage.DONE)
    }
}
