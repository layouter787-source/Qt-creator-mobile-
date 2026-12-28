package com.amatchstudio.code.buildengine

import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** Cache incremental por fingerprint de fontes, classpaths e configuração do compilador. */
class QBuildCompileCache(private val outputRoot: File) {
    private val cacheRoot = File(outputRoot, ".qbuild-cache")

    fun isUpToDate(moduleId: String, fingerprint: String, outputDirectory: File): Boolean {
        val marker = markerFor(moduleId)
        if (!marker.isFile || !outputDirectory.isDirectory) return false
        return runCatching {
            val lines = marker.readLines()
            lines.firstOrNull() == fingerprint &&
                (lines.getOrNull(1) == null || lines[1] == outputFingerprint(outputDirectory))
        }.getOrDefault(false)
    }

    fun markSuccessful(moduleId: String, fingerprint: String, outputDirectory: File? = null) {
        val outputHash = outputDirectory?.takeIf { it.isDirectory }?.let(::outputFingerprint)
        writeMarker(markerFor(moduleId), buildString {
            append(fingerprint).append('\n')
            if (outputHash != null) append(outputHash).append('\n')
        })
    }

    fun isTaskUpToDate(taskKey: String, fingerprint: String, outputs: List<File>): Boolean {
        if (outputs.isEmpty() || outputs.any { !it.exists() }) return false
        val marker = taskMarkerFor(taskKey)
        if (!marker.isFile) return false
        return runCatching {
            val lines = marker.readLines()
            lines.firstOrNull() == fingerprint &&
                lines.drop(1) == outputs.map { outputRecord(it) }
        }.getOrDefault(false)
    }

    fun hasTaskState(taskKey: String): Boolean = taskMarkerFor(taskKey).isFile

    /** Checks persisted output hashes independently from the source/config fingerprint. */
    fun areTaskOutputsIntact(taskKey: String, outputs: List<File>): Boolean {
        if (outputs.isEmpty() || outputs.any { !it.exists() }) return false
        val marker = taskMarkerFor(taskKey)
        if (!marker.isFile) return false
        return runCatching { marker.readLines().drop(1) == outputs.map { outputRecord(it) } }.getOrDefault(false)
    }

    fun markTaskSuccessful(taskKey: String, fingerprint: String, outputs: List<File>) {
        require(outputs.isNotEmpty() && outputs.all { it.exists() }) { "A tarefa incremental precisa produzir todos os artefatos declarados." }
        writeMarker(taskMarkerFor(taskKey), buildString {
            append(fingerprint).append('\n')
            outputs.forEach { append(outputRecord(it)).append('\n') }
        })
    }

    private fun writeMarker(marker: File, content: String) {
        cacheRoot.mkdirs()
        val temporary = File(cacheRoot, marker.name + ".tmp")
        temporary.writeText(content)
        try {
            Files.move(temporary.toPath(), marker.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temporary.toPath(), marker.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun invalidate(moduleId: String) {
        markerFor(moduleId).delete()
    }

    fun invalidateTask(taskKey: String) {
        taskMarkerFor(taskKey).delete()
    }

    fun fingerprint(
        signature: List<String>,
        inputFiles: List<File>,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
        }
        signature.forEach(::add)

        // Caminho calculado uma vez por ficheiro: são milhares e a ordenação compara-os muitas vezes.
        val expanded = java.util.TreeMap<String, File>()
        inputFiles.mapTo(LinkedHashSet()) { it.absoluteFile.normalize() }.forEach { input ->
            if (input.isDirectory) input.walkTopDown().filter { it.isFile }.forEach { expanded[it.path] = it }
            else expanded[input.path] = input
        }

        expanded.forEach { (path, file) ->
            add(path)
            if (file.isFile) {
                val length = file.length()
                add(length.toString())
                // JDK, compiladores e bibliotecas são centenas de MB: tamanho e data chegam para os identificar.
                if (length >= LARGE_FILE) add(file.lastModified().toString()) else digest.update(contentHash(file))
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

    private fun taskMarkerFor(taskKey: String): File {
        val root = cacheRoot.canonicalFile
        val keyHash = MessageDigest.getInstance("SHA-256")
            .digest(taskKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        val marker = File(cacheRoot, "task-$keyHash.sha256").canonicalFile
        require(marker.path.startsWith(root.path + File.separator)) { "Caminho de cache inválido." }
        return marker
    }

    private fun outputFingerprint(directory: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        directory.walkTopDown().filter { it.isFile }.map { it.relativeTo(directory).invariantSeparatorsPath to it }.sortedBy { it.first }
            .forEach { (path, file) ->
                digest.update(path.toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
                digest.update(file.length().toString().toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
                digest.update(contentHash(file))
            }
        return digest.digest().hexString()
    }

    private fun outputRecord(file: File): String {
        val path = Base64.getUrlEncoder().withoutPadding().encodeToString(file.absoluteFile.normalize().path.toByteArray(Charsets.UTF_8))
        if (file.isDirectory) return "$path:dir:${outputFingerprint(file)}"
        return "$path:${contentHash(file).hexString()}"
    }

    private companion object {
        const val LARGE_FILE = 1L shl 20
        const val SETTLED_MS = 5_000L

        /** Hash dos ficheiros grandes já lidos: JDK, compiladores e bibliotecas não mudam entre etapas. */
        val largeFiles = ConcurrentHashMap<String, Pair<String, ByteArray>>()

        fun contentHash(file: File): ByteArray {
            val length = file.length()
            val modified = file.lastModified()
            // Um ficheiro acabado de escrever ainda pode mudar sem a data mudar.
            val reusable = length >= LARGE_FILE && System.currentTimeMillis() - modified > SETTLED_MS
            val state = "$length:$modified"
            if (reusable) largeFiles[file.absolutePath]?.takeIf { it.first == state }?.let { return it.second }
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().also { if (reusable) largeFiles[file.absolutePath] = state to it }
        }
    }

    private fun ByteArray.hexString(): String = joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
}

/** Files that define a project build, excluding outputs and persistent cache state. */
object ProjectBuildInputs {
    private val excludedDirectories = setOf(
        ".git", ".gradle", ".amatch", ".qbuild", "build", ".cxx", "node_modules", "out",
    )

    fun collect(projectRoot: File): List<File> {
        val root = projectRoot.canonicalFile
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .onEnter { directory -> directory == root || directory.name !in excludedDirectories }
            .filter { it.isFile }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
            .toList()
    }
}
