package com.qtcreatormobile.app.ide

import com.qtcreatormobile.projectmodel.ProjectFiles
import java.io.File

/**
 * Fast lexical symbol index for editor completions.
 *
 * This is intentionally not advertised as semantic analysis: it collects identifiers from
 * project source files, is bounded by file/byte/symbol limits, and never blocks the UI thread.
 */
internal object ProjectSymbolIndexer {
    private val identifier = Regex("\\b[A-Za-z_][A-Za-z0-9_]{2,}\\b")
    private val sourceExtensions = setOf(
        "kt", "kts", "java", "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "hxx",
        "xml", "gradle", "properties", "yaml", "yml",
    )

    fun collect(
        project: File,
        maxFiles: Int = 400,
        maxBytes: Long = 4L * 1024 * 1024,
        maxSymbols: Int = 1_200,
    ): Set<String> {
        val symbols = LinkedHashSet<String>()
        var bytesRead = 0L
        val files = ProjectFiles.allTextFiles(project, limit = maxFiles)
            .filter { it.extension.lowercase() in sourceExtensions }

        for (file in files) {
            if (symbols.size >= maxSymbols || bytesRead >= maxBytes) break
            val allowance = (maxBytes - bytesRead).coerceAtMost(file.length()).toInt()
            if (allowance <= 0) break
            val source = runCatching {
                file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(allowance)
                    val count = input.read(buffer)
                    if (count <= 0) "" else String(buffer, 0, count, Charsets.UTF_8)
                }
            }.getOrDefault("")
            bytesRead += source.toByteArray(Charsets.UTF_8).size
            for (match in identifier.findAll(source)) {
                symbols += match.value
                if (symbols.size >= maxSymbols) break
            }
        }
        return symbols
    }
}
