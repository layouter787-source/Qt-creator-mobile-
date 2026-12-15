package com.amatchstudio.code.projectmodel

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File
import java.io.InputStream

/** Le o manifesto declarativo QBuild sem executar codigo fornecido pelo projeto. */
object BuildWorkspaceLoader {
    const val FILE_NAME = "amatch.build.yaml"
    const val LEGACY_FILE_NAME = "qtcm.build.yaml"

    fun fileFor(workspaceRoot: File): File {
        val current = File(workspaceRoot, FILE_NAME)
        return if (current.isFile) current else File(workspaceRoot, LEGACY_FILE_NAME)
    }

    fun loadFromFile(file: File): BuildWorkspace {
        val source = if (file.isFile) file else if (file.name == FILE_NAME && file.parentFile != null) {
            fileFor(file.parentFile!!)
        } else file
        if (!source.isFile) throw ProjectModelException("Manifesto QBuild nao encontrado: ${source.path}")
        val root = source.canonicalFile.parentFile
            ?: throw ProjectModelException("Nao foi possivel determinar a raiz do workspace.")
        val workspace = source.inputStream().use(::loadFromStream)
        workspace.validate()

        workspace.modules.forEach { module ->
            ensureInside(root, File(root, module.path), "modulo '${module.id}'")
            module.dependencies.filter { it.kind == BuildDependencyKind.FILE }.forEach { dependency ->
                ensureInside(root, File(root, dependency.notation), "dependencia local '${dependency.notation}'")
            }
        }
        return workspace
    }

    fun loadFromStream(input: InputStream): BuildWorkspace {
        val options = LoaderOptions().apply {
            maxAliasesForCollections = 20
            codePointLimit = 1_000_000
        }
        val yaml = Yaml(SafeConstructor(options))
        val root = asMap(yaml.load<Any?>(input), "raiz")
        val schemaVersion = (root["schemaVersion"] as? Number)?.toInt()
            ?: throw ProjectModelException("Campo 'schemaVersion' ausente ou invalido.")
        val name = root["name"]?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw ProjectModelException("Campo 'name' ausente ou vazio.")
        val moduleValues = root["modules"] as? List<*>
            ?: throw ProjectModelException("Campo 'modules' ausente ou invalido.")
        val modules = moduleValues.mapIndexed { index, raw ->
            parseModule(asMap(raw, "modules[$index]"))
        }
        return BuildWorkspace(schemaVersion, name, modules).also { it.validate() }
    }

    private fun parseModule(raw: Map<String, Any?>): BuildModule {
        val id = raw.requiredString("id")
        val path = raw.requiredString("path")
        val type = BuildModuleType.fromYaml(raw.requiredString("type"))
        val namespace = raw["namespace"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val minSdk = (raw["minSdk"] as? Number)?.toInt()
        val dependencies = (raw["dependencies"] as? List<*>).orEmpty().mapIndexed { index, item ->
            val dependency = asMap(item, "dependencies[$index] do modulo '$id'")
            val declarations = listOf("project", "maven", "file").filter { dependency.containsKey(it) }
            if (declarations.size != 1) {
                throw ProjectModelException(
                    "Dependencia $index do modulo '$id' deve declarar exatamente um de: project, maven ou file."
                )
            }
            val key = declarations.single()
            val notation = dependency[key]?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: throw ProjectModelException("Dependencia '$key' vazia no modulo '$id'.")
            val scope = BuildDependencyScope.fromYaml(
                dependency["scope"]?.toString() ?: BuildDependencyScope.IMPLEMENTATION.yamlValue
            )
            val kind = when (key) {
                "project" -> BuildDependencyKind.PROJECT
                "maven" -> BuildDependencyKind.MAVEN
                else -> BuildDependencyKind.FILE
            }
            BuildDependency(kind, notation, scope)
        }
        return BuildModule(id, path, type, namespace, minSdk, dependencies)
    }

    private fun asMap(value: Any?, label: String): Map<String, Any?> {
        val map = value as? Map<*, *>
            ?: throw ProjectModelException("Estrutura invalida em '$label': esperado um mapa YAML.")
        return map.entries.associate { (key, item) ->
            (key as? String ?: throw ProjectModelException("Chave YAML invalida em '$label'.")).toString() to item
        }
    }

    private fun Map<String, Any?>.requiredString(key: String): String =
        this[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw ProjectModelException("Campo obrigatorio ausente ou vazio: '$key'.")

    private fun ensureInside(root: File, child: File, label: String) {
        if (!child.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) {
            throw ProjectModelException("Caminho de $label sai da pasta do workspace.")
        }
    }
}
