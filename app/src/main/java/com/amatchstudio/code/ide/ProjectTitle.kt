package com.amatchstudio.code.ide

import com.amatchstudio.code.projectmodel.ProjectModelLoader
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Nome que o utilizador deu ao projeto ("AMATCH AI"); a pasta ("AMATCH-AI") não aceita espaços. */
internal object ProjectTitle {
    private val names = ConcurrentHashMap<String, Pair<Long, String>>()

    fun of(project: File): String {
        val manifest = ProjectModelLoader.fileFor(project)
        val stamp = manifest.lastModified()
        names[project.path]?.takeIf { it.first == stamp }?.let { return it.second }
        val name = manifest.takeIf(File::isFile)?.let { file ->
            runCatching { file.useLines { lines -> lines.firstNotNullOfOrNull(::nameIn) } }.getOrNull()
        } ?: project.name
        names[project.path] = stamp to name
        return name
    }

    internal fun nameIn(line: String): String? {
        if (!line.startsWith("name:")) return null
        val value = line.removePrefix("name:").trim()
        val quote = value.firstOrNull()
        val text = if (quote == '"' || quote == '\'') value.drop(1).substringBefore(quote) else value.substringBefore(" #")
        return text.trim().ifEmpty { null }
    }
}
