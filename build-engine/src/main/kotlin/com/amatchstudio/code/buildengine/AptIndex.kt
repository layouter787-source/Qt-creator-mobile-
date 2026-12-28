package com.amatchstudio.code.buildengine

data class AptDependency(
    val name: String,
    val architectureQualifier: String? = null,
    val versionOperator: String? = null,
    val version: String? = null,
    val architectureRestrictions: List<String> = emptyList(),
) {
    fun appliesTo(architecture: String): Boolean {
        val normalized = normalize(architecture)
        val qualifier = architectureQualifier?.lowercase()
        if (qualifier != null && qualifier !in setOf("any", "native", normalized, if (normalized == "aarch64") "arm64" else normalized)) return false
        if (architectureRestrictions.isEmpty()) return true
        val positive = architectureRestrictions.filterNot { it.startsWith("!") }
        val negative = architectureRestrictions.filter { it.startsWith("!") }.map { it.drop(1) }
        return (positive.isEmpty() || positive.any { normalize(it) == normalized }) &&
            negative.none { normalize(it) == normalized }
    }

    fun describe(): String = buildString {
        append(name)
        versionOperator?.let { append(" (").append(it).append(' ').append(version).append(')') }
    }

    private fun normalize(value: String) = when (value.lowercase()) {
        "arm64" -> "aarch64"
        else -> value.lowercase()
    }
}

data class AptPackage(
    val name: String,
    val filename: String,
    val depends: List<List<String>>,
    val sha256: String? = null,
    val size: Long? = null,
    val version: String? = null,
    val architecture: String? = null,
    val dependencyGroups: List<List<AptDependency>> = depends.map { group -> group.map { dependencyName -> AptDependency(dependencyName) } },
    val preDepends: List<List<AptDependency>> = emptyList(),
    val conflicts: List<List<AptDependency>> = emptyList(),
)

object AptIndexParser {
    fun parse(text: String): Map<String, AptPackage> {
        val packages = linkedMapOf<String, AptPackage>()
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        for (stanza in normalized.split(Regex("\n[ \t]*\n"))) {
            val fields = parseFields(stanza)
            val name = fields["Package"]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val filename = fields["Filename"]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val dependencies = parseDependencyGroups(fields["Depends"])
            packages[name] = AptPackage(
                name = name,
                filename = filename,
                depends = dependencies.map { group -> group.map { it.name } },
                sha256 = fields["SHA256"]?.trim()?.takeIf { it.isNotEmpty() },
                size = fields["Size"]?.trim()?.toLongOrNull(),
                version = fields["Version"]?.trim()?.takeIf { it.isNotEmpty() },
                architecture = fields["Architecture"]?.trim()?.takeIf { it.isNotEmpty() },
                dependencyGroups = dependencies,
                preDepends = parseDependencyGroups(fields["Pre-Depends"]),
                conflicts = parseDependencyGroups(fields["Conflicts"]) + parseDependencyGroups(fields["Breaks"]),
            )
        }
        return packages
    }

    fun parseDepends(raw: String?): List<List<String>> =
        parseDependencyGroups(raw).map { group -> group.map { it.name } }

    fun parseDependencyGroups(raw: String?): List<List<AptDependency>> {
        if (raw.isNullOrBlank()) return emptyList()
        return splitOutsideGroups(raw, ',').mapNotNull { group ->
            splitOutsideGroups(group, '|').mapNotNull(::parseAlternative).takeIf { it.isNotEmpty() }
        }
    }

    private fun parseAlternative(raw: String): AptDependency {
        var value = raw.trim()
        val restrictions = Regex("\\[([^\\]]+)\\]").find(value)
            ?.groupValues?.get(1)?.trim()?.split(Regex("\\s+")).orEmpty()
        value = Regex("\\[[^\\]]+\\]").replace(value, " ").trim()
        val match = Regex(
            "^([A-Za-z0-9][A-Za-z0-9+._-]*)(?::([A-Za-z0-9-]+))?(?:\\s*\\((<<|<=|=|>=|>>)\\s*([^)]+)\\))?$"
        ).matchEntire(value) ?: throw BuildEngineException("Dependência APT não suportada ou inválida: '$raw'.")
        return AptDependency(
            name = match.groupValues[1],
            architectureQualifier = match.groupValues[2].ifBlank { null },
            versionOperator = match.groupValues[3].ifBlank { null },
            version = match.groupValues[4].trim().ifBlank { null },
            architectureRestrictions = restrictions,
        )
    }

    private fun splitOutsideGroups(text: String, separator: Char): List<String> {
        val result = mutableListOf<String>()
        var round = 0
        var square = 0
        var start = 0
        text.forEachIndexed { i, c ->
            when (c) {
                '(' -> round++
                ')' -> round = (round - 1).coerceAtLeast(0)
                '[' -> square++
                ']' -> square = (square - 1).coerceAtLeast(0)
                separator -> if (round == 0 && square == 0) {
                    result += text.substring(start, i).trim()
                    start = i + 1
                }
            }
        }
        result += text.substring(start).trim()
        return result.filter { it.isNotEmpty() }
    }

    private fun parseFields(stanza: String): Map<String, String> {
        val fields = linkedMapOf<String, String>()
        var current: String? = null
        for (line in stanza.lines()) {
            if (line.isEmpty()) continue
            if (line[0] == ' ' || line[0] == '\t') {
                current?.let { key -> fields[key] = (fields[key].orEmpty() + " " + line.trim()).trim() }
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) {
                current = null
                continue
            }
            current = line.substring(0, colon).trim()
            fields[current] = line.substring(colon + 1).trim()
        }
        return fields
    }
}

/** Debian version order: epoch, upstream and revision; '~' sorts before end-of-string. */
object DebianVersionComparator {
    fun compare(left: String, right: String): Int {
        val (leftEpoch, leftValue) = epoch(left)
        val (rightEpoch, rightValue) = epoch(right)
        if (leftEpoch != rightEpoch) return leftEpoch.compareTo(rightEpoch)
        val (leftUpstream, leftRevision) = revision(leftValue)
        val (rightUpstream, rightRevision) = revision(rightValue)
        val upstream = comparePart(leftUpstream, rightUpstream)
        return if (upstream != 0) upstream else comparePart(leftRevision, rightRevision)
    }

    private fun epoch(value: String): Pair<Long, String> {
        val colon = value.indexOf(':')
        if (colon <= 0) return 0L to value
        return (value.substring(0, colon).toLongOrNull() ?: 0L) to value.substring(colon + 1)
    }

    private fun revision(value: String): Pair<String, String> {
        val dash = value.lastIndexOf('-')
        return if (dash < 0) value to "0" else value.substring(0, dash) to value.substring(dash + 1)
    }

    private fun comparePart(left: String, right: String): Int {
        var i = 0
        var j = 0
        while (i < left.length || j < right.length) {
            while ((i < left.length && !left[i].isDigit()) || (j < right.length && !right[j].isDigit())) {
                val a = if (i < left.length && !left[i].isDigit()) order(left[i]) else 0
                val b = if (j < right.length && !right[j].isDigit()) order(right[j]) else 0
                if (a != b) return a.compareTo(b)
                if (i < left.length && !left[i].isDigit()) i++
                if (j < right.length && !right[j].isDigit()) j++
            }
            while (i < left.length && left[i] == '0') i++
            while (j < right.length && right[j] == '0') j++
            val iStart = i
            val jStart = j
            while (i < left.length && left[i].isDigit()) i++
            while (j < right.length && right[j].isDigit()) j++
            val iLength = i - iStart
            val jLength = j - jStart
            if (iLength != jLength) return iLength.compareTo(jLength)
            for (offset in 0 until iLength) {
                val diff = left[iStart + offset].compareTo(right[jStart + offset])
                if (diff != 0) return diff
            }
        }
        return 0
    }

    private fun order(char: Char): Int = when {
        char == '~' -> -1
        char.isLetter() -> char.code
        else -> char.code + 256
    }
}

data class ResolvedPackage(
    val name: String,
    val downloadUrl: String,
    val sha256: String? = null,
    val size: Long? = null,
    val version: String? = null,
    val architecture: String? = null,
)

data class DependencyClosure(
    val packages: List<ResolvedPackage>,
    val unresolved: Set<String>,
)
