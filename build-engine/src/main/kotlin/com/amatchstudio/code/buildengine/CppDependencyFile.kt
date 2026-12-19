package com.amatchstudio.code.buildengine

import java.io.File

/** Reads the escaped prerequisite list emitted by Clang's `-MD -MF` Makefile format. */
fun readCppDependencies(file: File): List<File> {
    if (!file.isFile) return emptyList()
    val contents = runCatching { file.readText() }.getOrDefault("")
        .replace("\\\r\n", "")
        .replace("\\\n", "")
    val separator = contents.indexOf(':')
    if (separator < 0) return emptyList()
    val result = mutableListOf<File>()
    val token = StringBuilder()
    var escaped = false
    fun flush() {
        if (token.isNotEmpty()) {
            result += File(token.toString())
            token.setLength(0)
        }
    }
    for (character in contents.substring(separator + 1)) {
        when {
            escaped -> {
                token.append(character)
                escaped = false
            }
            character == '\\' -> escaped = true
            character.isWhitespace() -> flush()
            else -> token.append(character)
        }
    }
    if (escaped) token.append('\\')
    flush()
    return result.distinctBy { it.absoluteFile.normalize().path }
}

/** Candidate include paths make a newly added shadow header invalidate its consumers. */
fun cppIncludeCandidates(source: File, includeDirectories: List<File>): List<File> {
    if (!source.isFile) return emptyList()
    val includePattern = Regex("(?m)^\\s*#\\s*include\\s*([\"<])([^\">]+)[\">]")
    val candidates = includePattern.findAll(runCatching { source.readText() }.getOrDefault("")).flatMap { match ->
        val include = match.groupValues[2]
        val directories = if (match.groupValues[1] == "\"") {
            listOfNotNull(source.parentFile) + includeDirectories
        } else {
            includeDirectories
        }
        directories.map { File(it, include) }
    }
    return candidates.toList().distinctBy { it.absoluteFile.normalize().path }
}
