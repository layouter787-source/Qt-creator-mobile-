package com.amatchstudio.code.projectmodel

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File
import java.io.InputStream

/**
 * Carrega um `amatch.project.yaml` e retorna um [ProjectModel] validado.
 */
object ProjectModelLoader {
    const val FILE_NAME = "amatch.project.yaml"
    const val LEGACY_FILE_NAME = "qtcm.project.yaml"

    fun fileFor(projectRoot: File): File {
        val current = File(projectRoot, FILE_NAME)
        return if (current.isFile) current else File(projectRoot, LEGACY_FILE_NAME)
    }

    const val MAX_VERSION_CODE = 2_100_000_000

    /** Muda a versão no ficheiro do projeto e deixa o resto, comentários incluídos, como estava. */
    fun writeVersion(file: File, code: Int, name: String) {
        require(code in 1..MAX_VERSION_CODE) { "O número da versão deve estar entre 1 e $MAX_VERSION_CODE." }
        require(name.isNotBlank() && name.length <= 60 && name.none { it == '"' || it == '\\' || it.isISOControl() }) { "O nome da versão não é válido." }
        fun set(text: String, key: String, value: String): String {
            val line = Regex("(?m)^$key:.*$")
            if (line.containsMatchIn(text)) return line.replaceFirst(text, Regex.escapeReplacement("$key: $value"))
            return Regex("(?m)^package:.*$").replaceFirst(text, "$0\n" + Regex.escapeReplacement("$key: $value"))
        }
        val before = file.readText()
        val after = set(set(before, "version", "\"$name\""), "versionCode", code.toString())
        val check = loadFromStream(after.byteInputStream())
        check(check.versionCode == code && check.version == name) { "Não foi possível escrever a versão em ${file.name}." }
        if (after != before) file.writeText(after)
    }

    fun loadFromFile(file: File): ProjectModel {
        val source = if (file.isFile) file else if (file.name == FILE_NAME && file.parentFile != null) {
            fileFor(file.parentFile!!)
        } else file
        if (!source.isFile) {
            throw ProjectModelException("Arquivo de projeto não encontrado: ${source.path}")
        }
        return source.inputStream().use { loadFromStream(it) }
    }

    fun loadFromStream(input: InputStream): ProjectModel {
        // SafeConstructor: so le tipos basicos (mapas, listas, textos, numeros). O construtor
        // padrao do SnakeYAML tambem usa java.beans, que NAO existe no Android, e permite
        // instanciar classes arbitrarias a partir do arquivo - indesejavel para um projeto de terceiros.
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        @Suppress("UNCHECKED_CAST")
        val root = yaml.load<Any?>(input) as? Map<String, Any?>
            ?: throw ProjectModelException("amatch.project.yaml esta vazio ou mal formatado.")

        val name = root.requireString("name")
        val packageName = root.requireString("package")
        val version = root["version"]?.toString() ?: "0.1.0"

        val languages = (root["languages"] as? List<*>)
            ?.map { Language.fromYamlValue(it.toString()) }
            ?: throw ProjectModelException("Campo 'languages' ausente ou vazio.")

        val targetsRaw = root["targets"] as? List<*>
            ?: throw ProjectModelException("Campo 'targets' ausente ou vazio.")

        @Suppress("UNCHECKED_CAST")
        val targets = targetsRaw.map { parseTarget(it as Map<String, Any?>) }

        val model = ProjectModel(
            name = name,
            packageName = packageName,
            version = version,
            languages = languages,
            targets = targets,
            versionCode = (root["versionCode"] as? Number)?.toInt() ?: 1,
        )
        model.validate()
        return model
    }

    private fun parseTarget(raw: Map<String, Any?>): Target {
        val id = raw.requireString("id")
        val type = raw.requireString("type")
        val minSdk = (raw["minSdk"] as? Number)?.toInt()
            ?: throw ProjectModelException("Target '$id': campo 'minSdk' ausente ou inválido.")
        // Existing project files without these optional fields remain readable and retain their old
        // target behavior (targetSdk=minSdk); new templates always persist both values explicitly.
        val targetSdk = (raw["targetSdk"] as? Number)?.toInt() ?: minSdk
        val compileSdk = (raw["compileSdk"] as? Number)?.toInt() ?: AndroidSdkLevels.COMPILE_SDK

        @Suppress("UNCHECKED_CAST")
        val sourcesRaw = raw["sources"] as? Map<String, Any?> ?: emptyMap()
        val sources = TargetSources(
            c = sourcesRaw.stringList("c"),
            cpp = sourcesRaw.stringList("cpp"),
            kotlin = sourcesRaw.stringList("kotlin"),
            java = sourcesRaw.stringList("java"),
        )

        val nativeDepsRaw = raw["nativeDeps"] as? List<*> ?: emptyList<Any?>()
        val nativeDeps = nativeDepsRaw.map { depRaw ->
            @Suppress("UNCHECKED_CAST")
            val dep = depRaw as Map<String, Any?>
            NativeDependency(
                name = dep.requireString("name"),
                type = dep.requireString("type"),
                path = dep.requireString("path"),
            )
        }

        val entryPoint = EntryPoint.fromYamlValue(raw.requireString("entryPoint"))

        return Target(
            id = id,
            type = type,
            minSdk = minSdk,
            sources = sources,
            nativeDeps = nativeDeps,
            entryPoint = entryPoint,
            targetSdk = targetSdk,
            compileSdk = compileSdk,
        )
    }

    private fun Map<String, Any?>.requireString(key: String): String =
        this[key]?.toString() ?: throw ProjectModelException("Campo obrigatorio ausente: '$key'.")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.stringList(key: String): List<String> =
        (this[key] as? List<*>)?.map { it.toString() } ?: emptyList()
}
