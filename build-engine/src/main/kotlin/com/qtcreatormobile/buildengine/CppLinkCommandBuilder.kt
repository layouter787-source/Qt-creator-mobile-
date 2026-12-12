package com.qtcreatormobile.buildengine

import java.io.File

/**
 * Monta a linha de comando do clang para linkar varios .o num unico .so
 * (biblioteca compartilhada). clang serve como driver de link (invoca o lld).
 */
object CppLinkCommandBuilder {

    fun build(linkTask: LinkTask, objectFilePaths: List<String>, config: NdkConfig): List<String> {
        require(objectFilePaths.isNotEmpty()) {
            "LinkTask '${linkTask.id}' nao tem nenhum arquivo objeto para linkar."
        }

        return buildList {
            add(config.clangPath)
            add("--target=${NdkTarget.tripleFor(config)}")
            add("--sysroot=${config.sysrootPath}")
            // Clang's Android runtime archives are installed in the same prefix as clang:
            // <prefix>/bin/clang -> <prefix>/lib. Without this path lld cannot resolve
            // -l:libunwind.a / -l:libatomic.a even when ndk-sysroot installed them.
            val prefixLibDir = File(config.clangPath).parentFile?.parentFile?.resolve("lib")
            if (prefixLibDir?.isDirectory == true) {
                add("-L${prefixLibDir.absolutePath}")
            }
            add("-shared")
            add("-o")
            add(linkTask.outputPath)
            addAll(objectFilePaths)
            add("-landroid")
            add("-llog")
            add("-lc++_shared")
        }
    }
}
