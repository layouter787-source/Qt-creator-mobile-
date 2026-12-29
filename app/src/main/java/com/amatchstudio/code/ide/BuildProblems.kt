package com.amatchstudio.code.ide

private const val SOURCE = """(?:kts?|java|c|cc|cxx|cpp|h|hh|hpp|xml)"""
private val PLACED = Regex("""^(?:file://)?(.+?\.$SOURCE):(\d+)(?::\d+)?:\s*(?:fatal )?error:\s*(.+)$""", RegexOption.IGNORE_CASE)
private val UNPLACED = Regex("""^(?:[\w./-]+:\s*)?(?:fatal )?error:\s*(.+)$""", RegexOption.IGNORE_CASE)

/**
 * Os erros de uma compilação, um por linha, com o ficheiro e a linha quando o compilador os diz.
 * Se nenhum compilador explicou a falha, ficam as etapas que falharam.
 */
internal fun buildProblems(steps: List<BuildStepEntry>, log: List<BuildLogEntry>, project: String): List<BuildStepEntry> {
    val told = log.filter { it.channel == "STDERR" || it.channel == "STDOUT" }.mapNotNull { entry ->
        PLACED.find(entry.message)?.destructured?.let { (path, line, text) ->
            BuildStepEntry(entry.id, text, "FAILED", path.substringAfter("/projects/$project/") + ":$line")
        } ?: UNPLACED.find(entry.message)?.let { BuildStepEntry(entry.id, it.groupValues[1], "FAILED") }
    }.distinctBy { it.name to it.detail }
    return told.ifEmpty { steps.filter { it.status == "FAILED" } }
        .ifEmpty { log.filter { it.channel == "ERROR" }.map { BuildStepEntry(it.id, it.message, "FAILED") } }
}

/** Uma linha "[ESTADO] etapa (123 ms): explicação"; a explicação pode ter muitas linhas. */
internal data class BuildTaskStatus(val status: String, val name: String, val duration: String?, val detail: String) {
    companion object {
        private val SIMPLE = Regex("""^\[([A-Z-]+)]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
        private val TIMED = Regex("""^\[([A-Z-]+)]\s*(.*?)\s+\((\d+) ms\):\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)

        fun parse(message: String): BuildTaskStatus? =
            TIMED.find(message)?.destructured?.let { (status, name, time, detail) -> BuildTaskStatus(status, name, time, detail.trim()) }
                ?: SIMPLE.find(message)?.destructured?.let { (status, body) -> BuildTaskStatus(status, body.trim(), null, "") }
    }
}
