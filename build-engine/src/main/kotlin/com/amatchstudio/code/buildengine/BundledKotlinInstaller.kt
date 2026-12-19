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
 * Layout do Kotlin embutido no APK, gerado em tempo de build pelo Gradle (`:app`):
 *
 * ```
 * kotlin-toolchain/kotlin-compiler-<versao>.zip      distribuicao oficial do compilador (com os JARs de kotlinc/lib)
 * kotlin-toolchain (arquivo do compilador); compose-libs/<artefato>-<v>.jar (bibliotecas Compose/AndroidX)
 * kotlin-toolchain/SHA256SUMS                        "<sha256>  <tamanho>  <caminho>" por linha
 * ```
 *
 * A lista de bibliotecas e a mesma de [ComposeMaterial3Artifacts]; se o APK trouxer algo a menos,
 * [isAvailable] devolve false e o app cai no instalador por rede ([KotlinInstaller]).
 */
object BundledKotlin {
    const val ASSET_ROOT = "kotlin-toolchain"
    const val CHECKSUMS = "$ASSET_ROOT/SHA256SUMS"

    data class ChecksumEntry(val sha256: String, val size: Long)

    fun archivePath(): String = "$ASSET_ROOT/kotlin-compiler-${ComposeMaterial3Artifacts.KOTLIN_VERSION}.zip"

    /** Nomes dos jars de bibliotecas, iguais aos que o instalador por rede produz em `compose-libs/`. */
    fun libraryFileNames(): List<String> =
        (listOf(ComposeMaterial3Artifacts.composeCompilerPlugin) + ComposeMaterial3Artifacts.artifacts.map { it.first })
            .map { "${it.artifact}-${it.version}.jar" }

    fun libraryPath(fileName: String): String = "$ASSET_ROOT/compose-libs/$fileName"

    fun requiredPaths(): List<String> = listOf(archivePath(), CHECKSUMS) + libraryFileNames().map(::libraryPath)

    fun missingAssets(source: BundledAssetSource): List<String> = requiredPaths().filter { path ->
        val stream = runCatching { source.open(path) }.getOrNull()
        if (stream == null) {
            true
        } else {
            runCatching { stream.close() }
            false
        }
    }

    fun isAvailable(source: BundledAssetSource): Boolean = missingAssets(source).isEmpty()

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
        val missing = BundledKotlin.missingAssets(source)
        if (missing.isNotEmpty()) {
            throw BuildEngineException(
                "O Kotlin embutido esta incompleto neste APK (faltam: ${missing.joinToString()}). " +
                    "Gere o APK de novo com o build completo."
            )
        }
        val checksums = BundledKotlin.parseChecksums(source)
        val archivePath = BundledKotlin.archivePath()
        val libraryNames = BundledKotlin.libraryFileNames()

        val total = (listOf(archivePath) + libraryNames.map(BundledKotlin::libraryPath))
            .sumOf { checksums[it]?.size ?: 1L }
            .coerceAtLeast(1L)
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
            copyVerified(archivePath, archive, checksums[archivePath]?.sha256, ::advance)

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
            val librariesDir = File(installRootDir, "compose-libs")
            librariesDir.mkdirs()
            for (name in libraryNames) {
                val path = BundledKotlin.libraryPath(name)
                copyVerified(path, File(librariesDir, name), checksums[path]?.sha256, ::advance)
            }
            File(installRootDir, ".compose-bom-version")
                .writeText(ComposeMaterial3Artifacts.COMPOSE_BOM_VERSION)
            File(installRootDir, ".kotlin-version").writeText(ComposeMaterial3Artifacts.KOTLIN_VERSION)
            progressListener.onProgress(DownloadProgress(total, total))
        } finally {
            archive.delete()
            staging.deleteRecursively()
        }
    }

    private fun copyVerified(assetPath: String, destination: File, expectedSha256: String?, onBytes: (Int) -> Unit) {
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
            if (expectedSha256 != null && !actual.equals(expectedSha256, ignoreCase = true)) {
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
