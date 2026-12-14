package com.qtcreatormobile.app.ide

import android.app.Application
import android.net.Uri
import com.qtcreatormobile.projectmodel.GradleAndroidProjectImporter
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipInputStream

/** Safely extracts a user-selected project ZIP and converts its static Gradle model to QBuild. */
internal class GradleZipProjectImporter(private val app: Application) {
    companion object {
        private const val MAX_FILES = 25_000
        private const val MAX_FILE_BYTES = 128L * 1024L * 1024L
        private const val MAX_TOTAL_BYTES = 700L * 1024L * 1024L
        private const val MAX_ROOT_DEPTH = 5
        private val SKIP_SEGMENTS = setOf(".git", ".gradle", ".idea", "build", ".ds_store")
    }

    fun importProject(uri: Uri): File {
        val projectsRoot = File(app.filesDir, "projects").apply { mkdirs() }
        val staging = File(projectsRoot, ".gradle-import-" + UUID.randomUUID()).apply {
            if (!mkdirs()) throw IOException("Não foi possível preparar a importação.")
        }
        try {
            extract(uri, staging)
            val gradleRoot = findGradleRoot(staging)
            val report = GradleAndroidProjectImporter.importInto(gradleRoot)
            val safeName = report.projectName
                .replace(Regex("[^A-Za-z0-9._-]+"), "-")
                .trim('-', '.', '_')
                .take(48)
                .ifBlank { "AndroidProject" }
            var destination = File(projectsRoot, safeName)
            var suffix = 2
            while (destination.exists()) {
                destination = File(projectsRoot, safeName + "-" + suffix++)
            }
            if (!gradleRoot.renameTo(destination)) {
                throw IOException("Não foi possível mover o projeto importado para a pasta de projetos.")
            }
            staging.deleteRecursively()
            return destination
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    private fun extract(uri: Uri, destination: File) {
        val root = destination.canonicalFile
        var files = 0
        var totalBytes = 0L
        val seen = HashSet<String>()
        val input = app.contentResolver.openInputStream(uri)
            ?: throw IOException("Não foi possível abrir o ZIP selecionado.")
        input.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val normalized = entry.name.replace('\\', '/').trimEnd('/')
                    if (normalized.isBlank() || normalized.startsWith("/") ||
                        normalized.split('/').any { it == ".." || it == "." || it.isBlank() } ||
                        normalized.contains('\u0000')
                    ) {
                        throw IOException("O ZIP contém um caminho inválido: " + entry.name)
                    }
                    val segments = normalized.split('/')
                    if (segments.any { it.lowercase() in SKIP_SEGMENTS }) {
                        zip.closeEntry()
                        continue
                    }
                    val output = File(root, normalized).canonicalFile
                    if (!output.toPath().startsWith(root.toPath())) {
                        throw IOException("O ZIP tenta escrever fora da pasta de importação.")
                    }
                    val identity = output.relativeTo(root).invariantSeparatorsPath
                    if (!seen.add(identity)) throw IOException("O ZIP contém caminhos duplicados: " + identity)
                    if (entry.isDirectory) {
                        if (!output.mkdirs() && !output.isDirectory) throw IOException("Não foi possível criar uma pasta do ZIP.")
                    } else {
                        files++
                        if (files > MAX_FILES) throw IOException("O ZIP excede o limite de ficheiros da importação.")
                        if (entry.size > MAX_FILE_BYTES) throw IOException("Um ficheiro do ZIP excede 128 MiB: " + entry.name)
                        output.parentFile?.mkdirs()
                        var fileBytes = 0L
                        output.outputStream().buffered().use { out ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                fileBytes += count
                                totalBytes += count
                                if (fileBytes > MAX_FILE_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                    throw IOException("O conteúdo extraído excede os limites de segurança da importação.")
                                }
                                out.write(buffer, 0, count)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
        if (files == 0) throw IOException("O ZIP não contém ficheiros de projeto.")
    }

    private fun findGradleRoot(staging: File): File {
        val candidates = staging.walkTopDown()
            .onEnter { directory ->
                val depth = directory.relativeTo(staging).invariantSeparatorsPath
                    .takeIf { it != "." }?.count { it == '/' }?.plus(1) ?: 0
                depth <= MAX_ROOT_DEPTH && directory.name !in SKIP_SEGMENTS
            }
            .filter { it.isDirectory && (File(it, "settings.gradle").isFile || File(it, "settings.gradle.kts").isFile) }
            .take(3)
            .toList()
        if (candidates.size != 1) {
            throw IOException(
                if (candidates.isEmpty()) "Não encontrei settings.gradle(.kts) no ZIP."
                else "O ZIP contém mais de um projeto Gradle. Seleciona um ZIP com apenas um workspace."
            )
        }
        return candidates.single().canonicalFile
    }
}
