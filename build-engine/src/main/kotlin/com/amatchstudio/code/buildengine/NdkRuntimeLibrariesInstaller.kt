package com.amatchstudio.code.buildengine

import java.io.File

/**
 * Garante que as bibliotecas de runtime do Clang para Android (`libunwind.a`, `libatomic.a`)
 * estejam no prefixo Termux. Drivers recentes do Clang do Termux adicionam `-l:libunwind.a` ao
 * alvo Android, entao ter so o binario do compilador nao basta.
 *
 * O instalador concreto deve instalar o pacote Termux "ndk-sysroot" no mesmo prefixo do Clang.
 *
 * Origem: adotado da branch codex/amatch-creator-development (sem alteracoes de comportamento).
 * NAO verificado em aparelho: que o pacote `ndk-sysroot` realmente entrega essas duas bibliotecas
 * e uma premissa do codigo original; se nao entregar, a instalacao falha com a mensagem abaixo.
 */
class NdkRuntimeLibrariesInstaller(
    private val packageInstaller: ToolchainInstaller,
) : ToolchainInstaller {

    override fun install(installRootDir: File) {
        val libraryDir = File(installRootDir, "usr/lib")
        val required = REQUIRED_LIBRARIES.map { File(libraryDir, it) }
        if (!required.all { it.isFile && it.length() > 0L }) {
            packageInstaller.install(installRootDir)
        }

        val missing = required.filterNot { it.isFile && it.length() > 0L }
        if (missing.isNotEmpty()) {
            throw BuildEngineException(
                "O pacote ndk-sysroot terminou, mas faltam bibliotecas de runtime do Clang: " +
                    missing.joinToString { it.name } + ". Reinstale o ambiente C/C++."
            )
        }
        File(libraryDir, READY_MARKER).writeText("ok")
    }

    companion object {
        const val READY_MARKER = ".amatch-ndk-runtime-ready"
        val REQUIRED_LIBRARIES = listOf("libunwind.a", "libatomic.a")
    }
}
