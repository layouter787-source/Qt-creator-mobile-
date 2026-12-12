package com.qtcreatormobile.buildengine

import java.io.File

/**
 * Ensures the Android/Termux Clang runtime archives are installed in the Termux
 * prefix. Recent Termux Clang drivers add -l:libunwind.a and may use libatomic.a
 * when targeting Android, so having only the compiler binary is not sufficient.
 *
 * The concrete installer should install the official Termux "ndk-sysroot"
 * package into the same prefix as Clang.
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
        const val READY_MARKER = ".qtcm-ndk-runtime-ready"
        val REQUIRED_LIBRARIES = listOf("libunwind.a", "libatomic.a")
    }
}
