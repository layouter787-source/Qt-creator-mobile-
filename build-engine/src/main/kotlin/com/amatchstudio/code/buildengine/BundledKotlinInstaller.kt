package com.amatchstudio.code.buildengine

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Origem dos arquivos embutidos no app (no Android: os assets do APK). */
fun interface BundledAssetSource {
    /** Abre o arquivo embutido [path] (ex.: `kotlin-toolchain/...`), ou devolve null se ele nao existe. */
    fun open(path: String): InputStream?
}

/**
 * O Kotlin incluído no APK, gerado no build por [KotlinBundleGenerator]:
 *
 * ```
 * kotlin-toolchain/kotlin-compiler-<versão>.zip   distribuição oficial completa do compilador
 * kotlin-toolchain/maven/...                      bibliotecas Compose, AndroidX e kotlinx (layout Maven)
 * kotlin-toolchain/SHA256SUMS                     "<sha256>  <tamanho>  <caminho>" por linha
 * ```
 *
 * O SHA256SUMS é a lista do que existe: não há outra lista para ficar desatualizada.
 */
object BundledKotlin {
    const val ASSET_ROOT = "kotlin-toolchain"
    const val CHECKSUMS = "$ASSET_ROOT/SHA256SUMS"
    const val REPOSITORY = "maven"
    private const val READY_MARKER = ".bundle"

    data class ChecksumEntry(val sha256: String, val size: Long)

    fun archivePath(): String = "$ASSET_ROOT/kotlin-compiler-${KotlinLibraries.KOTLIN_VERSION}.zip"

    /** Instalado, completo e igual ao que vem neste APK. */
    fun isInstalled(source: BundledAssetSource, installRootDir: File): Boolean {
        val marker = File(installRootDir, READY_MARKER)
        val expected = source.open(CHECKSUMS)?.use { it.readBytes() } ?: return false
        return marker.isFile && marker.readBytes().contentEquals(expected)
    }

    internal fun markInstalled(source: BundledAssetSource, installRootDir: File) {
        val sums = source.open(CHECKSUMS)?.use { it.readBytes() } ?: throw BuildEngineException("Lista do Kotlin incluído ausente.")
        File(installRootDir, READY_MARKER).writeBytes(sums)
    }

    internal fun clearMarker(installRootDir: File) { File(installRootDir, READY_MARKER).delete() }

    fun parseChecksums(source: BundledAssetSource): Map<String, ChecksumEntry> {
        val stream = source.open(CHECKSUMS) ?: return emptyMap()
        val result = LinkedHashMap<String, ChecksumEntry>()
        stream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val parts = line.trim().split("  ", limit = 3)
                if (parts.size == 3) {
                    val size = parts[1].trim().toLongOrNull()
                    if (size != null && parts[0].length == 64) result[parts[2].trim()] = ChecksumEntry(parts[0].lowercase(), size)
                }
            }
        }
        return result
    }
}

/**
 * Instala o Kotlin (compilador + plugin Compose + bibliotecas) a partir dos arquivos embutidos no
 * app: nenhum download. Cada arquivo e copiado, verificado contra o SHA-256 gravado no build e so
 * entao colocado no lugar. A extracao do compilador usa uma pasta temporaria e so substitui a
 * instalacao anterior no fim, entao uma falha no meio nunca deixa um Kotlin pela metade.
 */
class BundledKotlinInstaller(
    private val source: BundledAssetSource,
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
) : ToolchainInstaller {

    override fun install(installRootDir: File) {
        val checksums = BundledKotlin.parseChecksums(source)
        val archivePath = BundledKotlin.archivePath()
        if (archivePath !in checksums) {
            throw BuildEngineException("Este APK foi gerado sem o Kotlin incluído (falta $archivePath).")
        }
        val repositoryPrefix = "${BundledKotlin.ASSET_ROOT}/${BundledKotlin.REPOSITORY}/"
        val libraries = checksums.keys.filter { it.startsWith(repositoryPrefix) }
        val total = (libraries + archivePath).sumOf { checksums.getValue(it).size }.coerceAtLeast(1L)
        BundledKotlin.clearMarker(installRootDir)
        var done = 0L
        fun advance(bytes: Int) {
            done += bytes
            progressListener.onProgress(DownloadProgress(done.coerceAtMost(total), total))
        }

        val parent = installRootDir.absoluteFile.parentFile
            ?: throw BuildEngineException("Pasta de instalacao invalida: $installRootDir")
        parent.mkdirs()
        val archive = File(parent, "kotlin-bundled-compiler.zip.tmp")
        val staging = File(parent, "kotlin-bundled-staging")

        try {
            stageListener.onStageChanged(ToolchainStage.EXTRACTING)
            copyVerified(archivePath, archive, checksums.getValue(archivePath).sha256, ::advance)

            staging.deleteRecursively()
            staging.mkdirs()
            ZipArchiveExtractor().extract(archive, staging)
            DirectoryFlattener.flattenSingleRoot(staging)
            archive.delete()

            val required = listOf("lib/kotlin-compiler.jar", "lib/kotlin-preloader.jar")
            val absent = required.filterNot { File(staging, it).isFile }
            if (absent.isNotEmpty()) {
                throw BuildEngineException(
                    "A distribuicao Kotlin embutida nao traz os ficheiros do compilador: ${absent.joinToString()}."
                )
            }

            // So agora a instalacao anterior e substituida, por nome, e de uma vez.
            installRootDir.mkdirs()
            for (child in staging.listFiles().orEmpty()) {
                val target = File(installRootDir, child.name)
                target.deleteRecursively()
                Files.move(child.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            staging.deleteRecursively()

            // O JAR do Kotlin inclui JAnsi Linux/glibc; o runtime do app usa Android/Bionic.
            AndroidJansiNativeSanitizer.sanitize(installRootDir)

            stageListener.onStageChanged(ToolchainStage.INTEGRATING)
            val repository = File(installRootDir, BundledKotlin.REPOSITORY)
            repository.deleteRecursively()
            for (path in libraries) {
                copyVerified(path, File(repository, path.removePrefix(repositoryPrefix)), checksums.getValue(path).sha256, ::advance)
            }
            BundledKotlin.markInstalled(source, installRootDir)
            progressListener.onProgress(DownloadProgress(total, total))
        } finally {
            archive.delete()
            staging.deleteRecursively()
        }
    }

    private fun copyVerified(assetPath: String, destination: File, expectedSha256: String, onBytes: (Int) -> Unit) {
        val input = source.open(assetPath)
            ?: throw BuildEngineException("Arquivo embutido ausente: $assetPath")
        destination.parentFile?.mkdirs()
        val partial = File(destination.parentFile, destination.name + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            input.use { stream ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        onBytes(read)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                throw BuildEngineException(
                    "O arquivo embutido $assetPath esta corrompido (SHA-256 $actual, esperado $expectedSha256). " +
                        "Reinstale o app."
                )
            }
            Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }
}
