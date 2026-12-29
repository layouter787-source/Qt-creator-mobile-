package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildModule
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

/**
 * Localiza fontes nas pastas convencionais Android src/main e nas raízes históricas
 * dos templates amatch. Não inclui testes, build/, ficheiros gerados nem links externos.
 */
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

        fun collect(directories: List<String>, extensions: Set<String>): List<File> {
            val files = linkedMapOf<String, File>()
            directories.forEach { relative ->
                val directory = File(moduleRoot, relative)
                if (!directory.exists()) return@forEach
                val canonicalDirectory = directory.canonicalFile
                if (!canonicalDirectory.toPath().startsWith(moduleRoot.toPath())) {
                    throw BuildEngineException("Source root simbólica sai da pasta do módulo: ${directory.path}")
                }
                if (!canonicalDirectory.isDirectory) return@forEach
                canonicalDirectory.walkTopDown()
                    .onEnter { it.canonicalFile.toPath().startsWith(moduleRoot.toPath()) && it.name != "build" }
                    .filter { it.isFile && extensions.any { extension -> it.extension.equals(extension, ignoreCase = true) } }
                    .forEach { file ->
                        val canonical = file.canonicalFile
                        if (!canonical.toPath().startsWith(moduleRoot.toPath())) {
                            throw BuildEngineException("Fonte simbólica sai da pasta do módulo: ${file.path}")
                        }
                        files[canonical.path] = canonical
                        if (files.size > MAX_SOURCE_FILES) {
                            throw BuildEngineException(
                                "Módulo '${module.id}' excede o limite de $MAX_SOURCE_FILES fontes.",
                            )
                        }
                    }
            }
            return files.values.sortedBy { it.relativeTo(moduleRoot).invariantSeparatorsPath }
        }

        val legacyRoot = module.path == "."
        val javaRoots = listOf("src/main/java") + if (legacyRoot) listOf("src/java") else emptyList()
        val kotlinRoots = listOf("src/main/kotlin") + if (legacyRoot) listOf("src/kotlin") else emptyList()
        val cRoots = listOf("src/main/c") + if (legacyRoot) listOf("src/c", "src/native") else emptyList()
        val cppRoots = listOf("src/main/cpp") + if (legacyRoot) listOf("src/cpp", "src/native", "src/c") else emptyList()
        val sourceRoot = File(moduleRoot, "src/main")
        val manifestCandidates = listOf(
            File(sourceRoot, "AndroidManifest.xml"),
            File(moduleRoot, "AndroidManifest.xml"),
        )
        val resourceCandidates = listOf(
            File(sourceRoot, "res"),
            File(moduleRoot, "res"),
        )
        val assetCandidates = listOf(
            File(sourceRoot, "assets"),
            File(moduleRoot, "assets"),
        )

        fun firstContainedDirectory(candidates: List<File>): File? = candidates.firstOrNull { candidate ->
            candidate.isDirectory && candidate.canonicalFile.toPath().startsWith(moduleRoot.toPath())
        }?.canonicalFile

        val manifest = manifestCandidates.firstOrNull { candidate ->
            candidate.isFile && candidate.canonicalFile.toPath().startsWith(moduleRoot.toPath())
        }?.canonicalFile

        return QBuildModuleSources(
            // O Android Studio guarda o Kotlin em src/main/java, e há quem misture as duas ao contrário.
            java = collect(javaRoots + kotlinRoots, setOf("java")),
            kotlin = collect(kotlinRoots + javaRoots, setOf("kt")),
            c = collect(cRoots, setOf("c")),
            cpp = collect(cppRoots, setOf("cpp", "cc", "cxx", "c++")),
            manifest = manifest,
            resourcesDirectory = firstContainedDirectory(resourceCandidates),
            assetsDirectory = firstContainedDirectory(assetCandidates),
        )
    }
}
