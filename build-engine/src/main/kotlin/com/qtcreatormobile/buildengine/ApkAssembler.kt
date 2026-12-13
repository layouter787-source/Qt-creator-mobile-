package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Adds generated DEX/native entries to the AAPT2 APK without changing the storage method
 * of AAPT2's manifest/resources. Native libraries and DEX are STORED for direct access.
 * The APK is replaced transactionally; the original stays intact if assembly fails.
 */
object ApkAssembler {

    fun addEntries(apkPath: String, entries: Map<String, String>) {
        require(entries.isNotEmpty()) { "Nenhuma entrada para adicionar ao APK." }
        val original = File(apkPath)
        require(original.isFile) { "APK base não encontrado: \${original.path}" }
        val temporary = File(original.parentFile ?: File("."), original.name + ".assemble.tmp")

        try {
            ZipFile(original).use { input ->
                val seen = linkedSetOf<String>()
                ZipOutputStream(temporary.outputStream().buffered()).use { output ->
                    input.comment?.let(output::setComment)

                    val oldEntries = input.entries()
                    while (oldEntries.hasMoreElements()) {
                        val sourceEntry = oldEntries.nextElement()
                        check(seen.add(sourceEntry.name)) {
                            "O APK base já contém uma entrada duplicada: \${sourceEntry.name}"
                        }
                        val copiedEntry = ZipEntry(sourceEntry.name).apply {
                            time = sourceEntry.time
                            comment = sourceEntry.comment
                            sourceEntry.extra?.let { extra = it }
                            method = if (sourceEntry.method == ZipEntry.STORED) {
                                size = sourceEntry.size
                                compressedSize = sourceEntry.size
                                crc = sourceEntry.crc
                                ZipEntry.STORED
                            } else {
                                ZipEntry.DEFLATED
                            }
                        }
                        output.putNextEntry(copiedEntry)
                        input.getInputStream(sourceEntry).use { it.copyTo(output) }
                        output.closeEntry()
                    }

                    entries.toSortedMap().forEach { (apkPath, sourcePath) ->
                        validateEntryPath(apkPath)
                        check(seen.add(apkPath)) {
                            "A entrada '\$apkPath' já existe no APK; não será sobrescrita silenciosamente."
                        }
                        val source = File(sourcePath)
                        check(source.isFile) { "Arquivo para empacotar não encontrado: \${source.path}" }

                        val crc = CRC32()
                        source.inputStream().buffered().use { stream ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                crc.update(buffer, 0, count)
                            }
                        }

                        val storedEntry = ZipEntry(apkPath).apply {
                            method = ZipEntry.STORED
                            size = source.length()
                            compressedSize = source.length()
                            this.crc = crc.value
                            time = source.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                        }
                        output.putNextEntry(storedEntry)
                        source.inputStream().buffered().use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
            }

            try {
                Files.move(
                    temporary.toPath(),
                    original.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: Exception) {
                Files.move(temporary.toPath(), original.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: Throwable) {
            runCatching { Files.deleteIfExists(temporary.toPath()) }
            if (error is BuildEngineException) throw error
            throw BuildEngineException("Falha ao montar o APK sem corromper o original: \${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun validateEntryPath(path: String) {
        require(path.isNotBlank() && !path.startsWith('/') && '\\\\' !in path) {
            "Caminho inválido dentro do APK: '\$path'."
        }
        require(path.split('/').none { it.isBlank() || it == "." || it == ".." }) {
            "Caminho inseguro dentro do APK: '\$path'."
        }
    }
}
