package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.BuildModule
import java.io.File

data class QBuildModuleSources(
    val java: List<File>,
    val kotlin: List<File>,
    val c: List<File>,
    val cpp: List<File>,
    val manifest: File?,
    val resourcesDirectory: File?,
    val assetsDirectory: File?,
)

/** Localiza fontes nas pastas convencionais src/main sem incluir build/, testes ou ficheiros gerados. */
object QBuildModuleSourceScanner {
    private const val MAX_SOURCE_FILES = 20_000

    fun scan(workspaceRoot: File, module: BuildModule): QBuildModuleSources {
        val root = workspaceRoot.canonicalFile
        val moduleRoot = File(root, module.path).canonicalFile
        if (!moduleRoot.toPath().startsWith(root.toPath())) {
            throw BuildEngineException("A pasta do módulo '${module.id}' sai da raiz do workspace.")
        }
        if (!moduleRoot.isDirectory) {
            throw BuildEngineException("A pasta do módulo '${module.id}' não existe: ${moduleRoot.path}")
        }

        fun collect(relative: String, extension: String): List<File> {
            val directory = File(moduleRoot, relative)
            if (!directory.isDirectory) return emptyList()
            val files = directory.walkTopDown()
                .onEnter { it.canonicalFile.toPath().startsWith(moduleRoot.toPath()) }
                .filter { it.isFile && it.extension.equals(extension, ignoreCase = true) }
                .onEach { file ->
                    if (!file.canonicalFile.toPath().startsWith(moduleRoot.toPath())) {
                        throw BuildEngineException("Fonte simbólica sai da pasta do módulo: ${file.path}")
                    }
                }
                .toList()
                .sortedBy { it.relativeTo(moduleRoot).invariantSeparatorsPath }
            if (files.size > MAX_SOURCE_FILES) {
                throw BuildEngineException("Módulo '${module.id}' excede o limite de $MAX_SOURCE_FILES fontes em $relative.")
            }
            return files
        }

        val sourceRoot = File(moduleRoot, "src/main")
        return QBuildModuleSources(
            java = collect("src/main/java", "java"),
            kotlin = collect("src/main/kotlin", "kt"),
            c = collect("src/main/c", "c"),
            cpp = collect("src/main/cpp", "cpp"),
            manifest = File(sourceRoot, "AndroidManifest.xml").takeIf { it.isFile },
            resourcesDirectory = File(sourceRoot, "res").takeIf { it.isDirectory },
            assetsDirectory = File(sourceRoot, "assets").takeIf { it.isDirectory },
        )
    }
}
