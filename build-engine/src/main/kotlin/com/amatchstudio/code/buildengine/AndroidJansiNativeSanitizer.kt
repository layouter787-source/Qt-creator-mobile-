package com.amatchstudio.code.buildengine

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Removes only JAnsi's glibc/Linux ARM64 native payload from Kotlin compiler jars.
 *
 * The on-device JDK is built for Android/Bionic, while the stock Kotlin distribution's
 * jansi-2.4.x Linux/arm64 resource is linked against glibc (libc.so.6). JAnsi can
 * continue in its Java fallback mode without this optional terminal JNI library.
 * Keep JAnsi classes and all non-Android native resources intact.
 */
internal object AndroidJansiNativeSanitizer {
    private const val UNSUPPORTED_ENTRY =
        "org/fusesource/jansi/internal/native/Linux/arm64/libjansi.so"

    /**
     * Rewrites only jars that contain the incompatible resource.
     * @return jars that were changed, for diagnostics/tests.
     */
    fun sanitize(toolchainRoot: File): List<File> {
        if (!toolchainRoot.isDirectory) return emptyList()

        val jars = toolchainRoot.walkTopDown()
            .filter {
                it.isFile &&
                    it.extension.equals("jar", ignoreCase = true) &&
                    it.name.contains("jansi", ignoreCase = true)
            }
            .toList()

        return jars.filter(::removeUnsupportedPayload)
    }

    private fun removeUnsupportedPayload(jarFile: File): Boolean {
        val tempFile = File(jarFile.parentFile, ".${jarFile.name}.android-jansi.tmp")
        var changed = false

        try {
            ZipFile(jarFile).use { input ->
                val entries = mutableListOf<ZipEntry>()
                val enumeration = input.entries()
                while (enumeration.hasMoreElements()) entries += enumeration.nextElement()

                if (entries.none { it.name == UNSUPPORTED_ENTRY }) return false

                ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile))).use { output ->
                    for (entry in entries) {
                        if (entry.name == UNSUPPORTED_ENTRY || isJarSignatureMetadata(entry.name)) {
                            changed = true
                            continue
                        }

                        val copy = ZipEntry(entry.name)
                        if (entry.time >= 0L) copy.time = entry.time
                        entry.comment?.let { copy.comment = it }

                        output.putNextEntry(copy)
                        if (!entry.isDirectory) {
                            input.getInputStream(entry).use { source -> source.copyTo(output) }
                        }
                        output.closeEntry()
                    }
                }
            }

            if (!changed) return false

            try {
                Files.move(
                    tempFile.toPath(),
                    jarFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: IOException) {
                Files.move(
                    tempFile.toPath(),
                    jarFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }

            ZipFile(jarFile).use { verified ->
                check(verified.getEntry(UNSUPPORTED_ENTRY) == null) {
                    "O recurso nativo Linux/glibc do JAnsi permaneceu no JAR."
                }
                check(verified.getEntry("org/fusesource/jansi/AnsiConsole.class") != null) {
                    "As classes Java do JAnsi foram perdidas ao adaptar o JAR."
                }
            }
            return true
        } catch (error: Exception) {
            tempFile.delete()
            throw IOException(
                "Não foi possível adaptar o JAnsi para Android no arquivo ${jarFile.name}: ${error.message}",
                error,
            )
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun isJarSignatureMetadata(name: String): Boolean {
        val normalized = name.uppercase(Locale.ROOT)
        if (!normalized.startsWith("META-INF/")) return false
        val fileName = normalized.removePrefix("META-INF/")
        if ('/' in fileName) return false
        return fileName.startsWith("SIG-") ||
            fileName.endsWith(".SF") ||
            fileName.endsWith(".RSA") ||
            fileName.endsWith(".DSA") ||
            fileName.endsWith(".EC")
    }
}