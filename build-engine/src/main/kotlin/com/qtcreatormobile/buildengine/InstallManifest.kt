package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Manifesto de instalação de um toolchain: o que foi instalado (ferramenta, versão, origem) e o
 * SHA-256 de cada arquivo obrigatório. Serve para provar, depois, que a instalação continua íntegra
 * — a mera existência do binário não prova isso.
 *
 * Formato texto, uma entrada por linha:
 * ```
 * tool=clang
 * version=...
 * source=...
 * file=<sha256>  <caminho relativo>
 * ```
 */
data class InstallManifest(
    val toolId: String,
    val version: String,
    val source: String,
    /** caminho relativo → SHA-256 (hex minúsculo). */
    val files: Map<String, String>,
)

/** Descreve o manifesto a gravar/verificar para um toolchain. */
data class ManifestSpec(
    val toolId: String,
    val version: String,
    val source: String,
    /** Arquivos (relativos à raiz de instalação) que precisam existir e ter hash registrado. */
    val requiredFiles: List<String>,
)

sealed class ManifestVerification {
    /** Nenhum manifesto gravado (instalação antiga ou interrompida). */
    object Missing : ManifestVerification()
    object Ok : ManifestVerification()
    data class Invalid(val problems: List<String>) : ManifestVerification()
}

object InstallManifestStore {
    const val FILE_NAME = ".install-manifest"
    private const val HASH_SEPARATOR = "  "

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Calcula os hashes de [spec] e grava o manifesto de forma atômica (tmp + rename). */
    fun write(installRoot: File, spec: ManifestSpec): InstallManifest {
        val hashes = LinkedHashMap<String, String>()
        for (relative in spec.requiredFiles) {
            val file = File(installRoot, relative)
            if (!file.isFile) {
                throw BuildEngineException("Não foi possível gravar o manifesto de ${spec.toolId}: arquivo obrigatório ausente: $relative")
            }
            hashes[relative] = sha256(file)
        }
        val manifest = InstallManifest(spec.toolId, spec.version, spec.source, hashes)
        val text = buildString {
            appendLine("tool=${manifest.toolId}")
            appendLine("version=${manifest.version}")
            appendLine("source=${manifest.source}")
            manifest.files.forEach { (path, hash) -> appendLine("file=$hash$HASH_SEPARATOR$path") }
        }
        installRoot.mkdirs()
        val tmp = File(installRoot, "$FILE_NAME.tmp")
        tmp.writeText(text)
        Files.move(tmp.toPath(), File(installRoot, FILE_NAME).toPath(), StandardCopyOption.REPLACE_EXISTING)
        return manifest
    }

    fun read(installRoot: File): InstallManifest? {
        val file = File(installRoot, FILE_NAME)
        if (!file.isFile) return null
        var tool: String? = null
        var version: String? = null
        var source: String? = null
        val files = LinkedHashMap<String, String>()
        for (line in file.readLines()) {
            when {
                line.startsWith("tool=") -> tool = line.removePrefix("tool=")
                line.startsWith("version=") -> version = line.removePrefix("version=")
                line.startsWith("source=") -> source = line.removePrefix("source=")
                line.startsWith("file=") -> {
                    val entry = line.removePrefix("file=")
                    val hash = entry.substringBefore(HASH_SEPARATOR, "")
                    val path = entry.substringAfter(HASH_SEPARATOR, "")
                    if (hash.isEmpty() || path.isEmpty()) return null
                    files[path] = hash
                }
            }
        }
        if (tool == null || version == null || source == null) return null
        return InstallManifest(tool, version, source, files)
    }

    /** Confere se cada arquivo do manifesto existe e mantém o hash gravado. */
    fun verify(installRoot: File): ManifestVerification {
        val manifest = read(installRoot) ?: return if (File(installRoot, FILE_NAME).isFile) {
            ManifestVerification.Invalid(listOf("manifesto ilegível ou incompleto"))
        } else {
            ManifestVerification.Missing
        }
        val problems = mutableListOf<String>()
        for ((relative, expected) in manifest.files) {
            val file = File(installRoot, relative)
            if (!file.isFile) {
                problems += "ausente: $relative"
            } else if (!sha256(file).equals(expected, ignoreCase = true)) {
                problems += "hash diferente: $relative"
            }
        }
        return if (problems.isEmpty()) ManifestVerification.Ok else ManifestVerification.Invalid(problems)
    }
}
