package com.amatchstudio.code.buildengine

import java.io.File
import java.util.zip.ZipFile

data class AarArtifactContents(
    val rootDirectory: File,
    val classJars: List<File>,
    val resourcesDirectory: File?,
    val assetsDirectory: File?,
    val jniLibraries: Map<String, List<File>>,
    val manifestFile: File?,
    val consumerRulesFile: File?,
    val proguardRulesFile: File?,
)

/** Extrai e preserva os componentes relevantes de um AAR para o merge posterior do QBuild. */
object AarArtifactExtractor {
    private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 256L * 1024 * 1024

    fun extract(aarFile: File, destinationDirectory: File): AarArtifactContents {
        if (!aarFile.isFile || aarFile.length() == 0L) {
            throw BuildEngineException("AAR inexistente ou vazio: " + aarFile)
        }
        destinationDirectory.mkdirs()
        val root = destinationDirectory.canonicalFile
        var totalBytes = 0L

        ZipFile(aarFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (!isRelevant(name) || entry.isDirectory) continue
                validateEntryName(name)
                if (entry.size > MAX_ENTRY_BYTES) {
                    throw BuildEngineException("Entrada AAR excede o limite: " + name)
                }

                val output = File(destinationDirectory, name)
                val canonicalOutput = output.canonicalFile
                if (!canonicalOutput.path.startsWith(root.path + File.separator)) {
                    throw BuildEngineException("Entrada AAR recusada por sair da pasta: " + name)
                }
                output.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    output.outputStream().buffered().use { stream ->
                        val buffer = ByteArray(32 * 1024)
                        var entryBytes = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            entryBytes += read
                            totalBytes += read
                            if (entryBytes > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                throw BuildEngineException("AAR excede os limites de extração segura.")
                            }
                            stream.write(buffer, 0, read)
                        }
                    }
                }
            }
        }

        return describe(destinationDirectory)
    }

    /** O conteúdo de um AAR já extraído nesta pasta. */
    fun describe(destinationDirectory: File): AarArtifactContents {
        val classJars = mutableListOf<File>()
        File(destinationDirectory, "classes.jar").takeIf { it.isFile }?.let(classJars::add)
        val libs = File(destinationDirectory, "libs")
        if (libs.isDirectory) {
            libs.walkTopDown()
                .filter { it.isFile && it.extension.equals("jar", ignoreCase = true) }
                .sortedBy { it.relativeTo(destinationDirectory).path }
                .forEach(classJars::add)
        }

        val jni = linkedMapOf<String, List<File>>()
        val jniRoot = File(destinationDirectory, "jni")
        if (jniRoot.isDirectory) {
            jniRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { abi ->
                val libraries = abi.walkTopDown()
                    .filter { it.isFile && it.extension == "so" }
                    .sortedBy { it.name }
                    .toList()
                if (libraries.isNotEmpty()) jni[abi.name] = libraries
            }
        }

        return AarArtifactContents(
            destinationDirectory,
            classJars,
            File(destinationDirectory, "res").takeIf { it.isDirectory },
            File(destinationDirectory, "assets").takeIf { it.isDirectory },
            jni,
            File(destinationDirectory, "AndroidManifest.xml").takeIf { it.isFile },
            File(destinationDirectory, "consumer-rules.pro").takeIf { it.isFile },
            File(destinationDirectory, "proguard.txt").takeIf { it.isFile },
        )
    }

    private fun isRelevant(name: String): Boolean =
        name == "classes.jar" ||
            (name.startsWith("libs/") && name.endsWith(".jar", ignoreCase = true)) ||
            name.startsWith("res/") ||
            name.startsWith("assets/") ||
            name.startsWith("jni/") ||
            name in setOf("AndroidManifest.xml", "consumer-rules.pro", "proguard.txt", "R.txt", "public.txt", "lint.jar", "annotations.zip")

    private fun validateEntryName(name: String) {
        if (name.isBlank() || name.startsWith('/') || name.contains('\\') ||
            name.split('/').any { it.isBlank() || it == "." || it == ".." }
        ) {
            throw BuildEngineException("Caminho de entrada AAR inválido: " + name)
        }
    }
}
