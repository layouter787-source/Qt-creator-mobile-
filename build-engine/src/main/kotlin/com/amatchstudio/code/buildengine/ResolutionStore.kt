package com.amatchstudio.code.buildengine

import java.io.File
import java.security.MessageDigest

/**
 * Guarda em disco o resultado de resolver um conjunto de dependências. Os mesmos pedidos dão sempre as mesmas
 * versões exatas, e percorrer dezenas de POMs em cada compilação é o que mais demora num telemóvel.
 */
internal class ResolutionStore(private val directory: File) {
    /** [hashes]: SHA-256 dos AAR, para não os voltar a ler. */
    data class Entry(val result: MavenResolutionResult, val hashes: Map<File, String>)

    fun load(key: String): Entry? = runCatching {
        val lines = file(key).takeIf(File::isFile)?.readLines() ?: return null
        if (lines.firstOrNull() != HEADER) return null
        val artifacts = mutableListOf<MavenResolvedArtifact>()
        val conflicts = mutableListOf<MavenVersionConflict>()
        val versions = linkedMapOf<String, String>()
        val hashes = HashMap<File, String>()
        lines.drop(1).map { it.split('\t') }.forEach { f ->
            when (f[0]) {
                "A" -> {
                    val file = File(f[5])
                    // Se um ficheiro foi apagado ou mudou de tamanho, resolve-se de novo.
                    if (!file.isFile || file.length() != f[6].toLong()) return null
                    artifacts += MavenResolvedArtifact(MavenCoordinate(f[1], f[2], f[3]), f[4], file, f[7].toInt(), f[8].ifEmpty { null }, f[9])
                    if (f[10].isNotEmpty()) hashes[file] = f[10]
                }
                "C" -> conflicts += MavenVersionConflict(f[1], f[2], f[3], f[4])
                "V" -> versions[f[1]] = f[2]
            }
        }
        Entry(MavenResolutionResult(artifacts, conflicts, versions), hashes)
    }.getOrNull()

    fun save(key: String, result: MavenResolutionResult): Entry {
        val hashes = result.artifacts.filter { it.extension == "aar" }.associate { it.file to sha256Of(it.file) }
        runCatching {
            directory.mkdirs()
            val temporary = File.createTempFile("resolution-", ".tmp", directory)
            temporary.writeText(buildString {
                appendLine(HEADER)
                result.artifacts.forEach { a ->
                    val c = a.coordinate
                    appendLine(listOf("A", c.group, c.artifact, c.version, a.extension, a.file.absolutePath, a.file.length(), a.depth, a.requestedBy.orEmpty(), a.scope, hashes[a.file].orEmpty()).joinToString("\t"))
                }
                result.conflicts.forEach { appendLine("C\t${it.group}\t${it.artifact}\t${it.selectedVersion}\t${it.ignoredVersion}") }
                result.selectedVersions.forEach { (name, version) -> appendLine("V\t$name\t$version") }
            })
            if (!temporary.renameTo(file(key))) temporary.delete()
        }
        return Entry(result, hashes)
    }

    private fun file(key: String) = File(directory, "$key.txt")

    companion object {
        private const val HEADER = "resolution-v1"

        fun key(resolver: MavenDependencyResolver, requests: List<MavenDependencyRequest>): String =
            MessageDigest.getInstance("SHA-256").digest((resolver.identity + "\n" + requests.joinToString("\n")).toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
