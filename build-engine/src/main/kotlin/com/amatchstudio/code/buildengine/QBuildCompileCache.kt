package com.amatchstudio.code.buildengine

import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Cache incremental por fingerprint de fontes, classpaths e configuração do compilador. */
class QBuildCompileCache(private val outputRoot: File) {
    private val cacheRoot = File(outputRoot, ".qbuild-cache")

    fun isUpToDate(moduleId: String, fingerprint: String, outputDirectory: File): Boolean {
        val marker = markerFor(moduleId)
        return marker.isFile && outputDirectory.isDirectory &&
            runCatching { marker.readText().trim() == fingerprint }.getOrDefault(false)
    }

    fun markSuccessful(moduleId: String, fingerprint: String) {
        cacheRoot.mkdirs()
        val marker = markerFor(moduleId)
        val temporary = File(cacheRoot, marker.name + ".tmp")
        temporary.writeText(fingerprint + "\n")
        try {
            Files.move(temporary.toPath(), marker.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temporary.toPath(), marker.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun invalidate(moduleId: String) {
        markerFor(moduleId).delete()
    }

    fun fingerprint(
        signature: List<String>,
        inputFiles: List<File>,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        signature.forEach(::add)

        val expanded = inputFiles.flatMap { input ->
            when {
                input.isDirectory -> input.walkTopDown()
                    .filter { it.isFile }
                    .sortedBy { it.relativeTo(input).invariantSeparatorsPath }
                    .toList()
                input.isFile -> listOf(input)
                else -> listOf(input)
            }
        }.distinctBy { it.absoluteFile.normalize().path }
            .sortedBy { it.absoluteFile.normalize().path }

        expanded.forEach { file ->
            add(file.absoluteFile.normalize().path)
            if (file.isFile) {
                add(file.length().toString())
                file.inputStream().buffered().use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                }
            } else {
                add("missing")
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun markerFor(moduleId: String): File {
        require(Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$").matches(moduleId)) {
            "ID de módulo inválido para cache: $moduleId"
        }
        val root = cacheRoot.canonicalFile
        val marker = File(cacheRoot, moduleId + ".sha256").canonicalFile
        require(marker.path.startsWith(root.path + File.separator)) { "Caminho de cache inválido." }
        return marker
    }
}
