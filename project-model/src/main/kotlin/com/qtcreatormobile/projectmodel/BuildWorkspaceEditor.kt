package com.qtcreatormobile.projectmodel

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Serializa o manifesto QBuild de forma deterministica e substitui-o atomicamente.
 * A escrita nunca executa scripts nem aceita caminhos fora da raiz do projeto.
 */
object BuildWorkspaceEditor {
    fun save(rootDirectory: File, workspace: BuildWorkspace) {
        workspace.validate()
        val root = rootDirectory.canonicalFile
        require(root.isDirectory) { "A raiz do projeto não existe." }

        workspace.modules.forEach { module ->
            ensureInside(root, File(root, module.path), "módulo '${module.id}'")
            module.dependencies.filter { it.kind == BuildDependencyKind.FILE }.forEach { dependency ->
                ensureInside(
                    root,
                    File(File(root, module.path), dependency.notation),
                    "dependência local do módulo '${module.id}'",
                )
            }
        }

        val manifest = File(root, BuildWorkspaceLoader.FILE_NAME)
        require(manifest.canonicalFile.toPath().startsWith(root.toPath())) {
            "O manifesto não pode apontar para fora do projeto."
        }
        val temporary = File(root, ".${BuildWorkspaceLoader.FILE_NAME}.tmp")
        require(temporary.canonicalFile.toPath().startsWith(root.toPath())) {
            "O ficheiro temporário do manifesto sai da pasta do projeto."
        }
        try {
            temporary.writeText(serialize(workspace), Charsets.UTF_8)
            try {
                Files.move(
                    temporary.toPath(),
                    manifest.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(
                    temporary.toPath(),
                    manifest.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            temporary.delete()
        }
        // Re-read the exact file that the build pipeline will consume.
        BuildWorkspaceLoader.loadFromFile(manifest)
    }

    fun serialize(workspace: BuildWorkspace): String {
        workspace.validate()
        return buildString {
            appendLine("schemaVersion: ${workspace.schemaVersion}")
            appendLine("name: ${quote(workspace.name)}")
            appendLine("modules:")
            workspace.modules.forEach { module ->
                appendLine("  - id: ${quote(module.id)}")
                appendLine("    path: ${quote(module.path)}")
                appendLine("    type: ${quote(module.type.yamlValue)}")
                module.namespace?.let { appendLine("    namespace: ${quote(it)}") }
                module.minSdk?.let { appendLine("    minSdk: $it") }
                if (module.dependencies.isNotEmpty()) {
                    appendLine("    dependencies:")
                    module.dependencies.forEach { dependency ->
                        val key = when (dependency.kind) {
                            BuildDependencyKind.PROJECT -> "project"
                            BuildDependencyKind.MAVEN -> "maven"
                            BuildDependencyKind.FILE -> "file"
                        }
                        appendLine("      - $key: ${quote(dependency.notation)}")
                        appendLine("        scope: ${quote(dependency.scope.yamlValue)}")
                    }
                }
            }
        }
    }

    private fun quote(value: String): String = "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t") + "\""

    private fun ensureInside(root: File, child: File, label: String) {
        require(child.canonicalFile.toPath().startsWith(root.toPath())) {
            "O caminho de $label sai da pasta do projeto."
        }
    }
}
