package com.qtcreatormobile.buildengine

import java.io.File

/**
 * Sabe como colocar o binario do toolchain no disco. A implementacao real
 * (baixar de uma URL, extrair, etc.) fica nos instaladores concretos.
 */
interface ToolchainInstaller {
    /** Deve deixar, ao final, o toolchain completo dentro de `installRootDir`. */
    fun install(installRootDir: File)
}

/**
 * Garante que um toolchain esteja disponivel antes de qualquer compilacao.
 *
 * IMPORTANTE: [installRootDir] e passado explicitamente, e NAO derivado de
 * `expectedBinaryPath.parentFile` - um toolchain quase sempre extrai uma
 * arvore inteira (ex.: `usr/bin/`, `usr/lib/` do Termux), e o binario que
 * verificamos pode estar varios niveis abaixo da raiz da instalacao.
 *
 * Comportamento padrao (sem [manifest]): se o binario ja existir, nao faz nada. Caso contrario,
 * delega a instalacao e valida o resultado. Emite INTEGRATING e DONE.
 *
 * Com [manifest] (opcional): alem de existir, a instalacao precisa bater com o manifesto gravado
 * (hash de cada arquivo obrigatorio).
 *  - Manifesto ausente e binario presente: instalacao anterior ao manifesto; ele e gravado agora
 *    (os hashes registrados sao os do que ja esta no disco).
 *  - Manifesto invalido (arquivo ausente ou alterado): a instalacao e considerada corrompida;
 *    so os arquivos do manifesto e os marcadores de pacote sao removidos (a pasta pode conter
 *    outras coisas, como o sysroot do NDK) e o toolchain e instalado de novo.
 *  - Apos instalar, o manifesto e gravado.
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

        var needsInstall = !binaryFile.exists()
        var manifestMissing = false
        if (manifest != null) {
            when (InstallManifestStore.verify(installRootDir, manifest.toolId)) {
                is ManifestVerification.Ok -> Unit
                is ManifestVerification.Missing -> manifestMissing = true
                is ManifestVerification.Invalid -> {
                    // Instalacao corrompida: recomeca em vez de confiar em arquivos alterados.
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

        if (!binaryFile.exists()) {
            throw BuildEngineException(
                "Instalacao do toolchain terminou mas o binario nao foi encontrado em: $expectedBinaryPath"
            )
        }

        if (manifest != null && (needsInstall || manifestMissing)) {
            InstallManifestStore.write(installRootDir, manifest)
        }

        stageListener.onStageChanged(ToolchainStage.DONE)
    }
}
