package com.amatchstudio.code.buildengine

import java.io.File

/**
 * Monta a linha de comando do clang para linkar varios .o num unico .so
 * (biblioteca compartilhada). clang serve como driver de link (invoca o lld).
 */
object CppLinkCommandBuilder {

    fun build(
        linkTask: LinkTask,
        objectFilePaths: List<String>,
        config: NdkConfig,
        sharedLibraryPaths: List<String> = emptyList(),
    ): List<String> {
        require(objectFilePaths.isNotEmpty()) {
            "LinkTask '${linkTask.id}' nao tem nenhum arquivo objeto para linkar."
        }

        return buildList {
            add(config.clangPath)
            add("--target=${NdkTarget.tripleFor(config)}")
            add("--sysroot=${config.sysrootPath}")
            // As bibliotecas de runtime do Clang (libunwind.a, libatomic.a) ficam no mesmo prefixo do
            // clang: <prefixo>/bin/clang -> <prefixo>/lib. Sem este -L o lld nao resolve
            // -l:libunwind.a / -l:libatomic.a mesmo com o pacote ndk-sysroot instalado.
            val prefixLibDir = File(config.clangPath).parentFile?.parentFile?.resolve("lib")
            if (prefixLibDir != null) {
                add("-L${prefixLibDir.absolutePath}")
            }
            add("-shared")
            add("-Wl,-soname,lib${linkTask.targetId}.so")
            add("-o")
            add(linkTask.outputPath)
            addAll(objectFilePaths)
            addAll(sharedLibraryPaths)
            add("-landroid")
            add("-llog")
            add("-lc++_shared")
        }
    }
}
