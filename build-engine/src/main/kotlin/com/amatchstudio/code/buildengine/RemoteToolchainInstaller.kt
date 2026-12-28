package com.amatchstudio.code.buildengine

import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Baixa um arquivo de uma URL para um destino no disco, reportando progresso. */
interface Downloader {
    fun download(url: String, destination: File, listener: DownloadProgressListener)
}

/** O servidor respondeu que não tem ou não dá o ficheiro: repetir o pedido não muda nada. */
class DownloadRejectedException(val code: Int, url: String) : IOException("Servidor respondeu HTTP $code para $url")

class DownloadPausedException : IOException("Download pausado; será retomado quando continuar.")

/** Controle compartilhado entre a UI e o downloader ativo. */
class DownloadControl {
    private val paused = AtomicBoolean(false)
    /** Pode haver várias transferências ao mesmo tempo; a pausa tem de as cortar a todas. */
    private val active = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    fun isPaused(): Boolean = paused.get()

    fun pause() {
        paused.set(true)
        active.forEach { active.remove(it); it.disconnect() }
    }

    fun resume() { paused.set(false) }

    internal fun bind(connection: HttpURLConnection) {
        active.add(connection)
        if (paused.get()) connection.disconnect()
    }

    internal fun unbind(connection: HttpURLConnection) {
        active.remove(connection)
    }
}

/** Validação do cabeçalho `Content-Range` de respostas HTTP 206. */
object RangeValidation {
    private val CONTENT_RANGE = Regex("""^\s*bytes\s+(\d+)-(\d+)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE)

    /** `true` se [contentRange] (ex.: `bytes 100-999/1000`) começa exatamente em [expectedStart]. */
    fun startsAt(contentRange: String?, expectedStart: Long): Boolean {
        if (contentRange == null) return false
        val match = CONTENT_RANGE.find(contentRange) ?: return false
        return match.groupValues[1].toLongOrNull() == expectedStart
    }
}

/**
 * Downloader HTTP com retoma (.part + Range), retries com backoff exponencial e validação estrita de
 * Content-Range. Base: HttpDownloader de codex/amatch-creator-development, com a validação de
 * Content-Range centralizada em [RangeValidation] (testada).
 */
class HttpDownloader(private val control: DownloadControl = DownloadControl()) : Downloader {
    private companion object {
        private const val MAX_RETRIES = 4
        private const val RETRY_BASE_DELAY_MS = 1_000L
        private const val CONNECT_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val BUFFER_SIZE = 64 * 1024
        // Invalidates .part files created by older builds that allowed transparent gzip decoding.
        private const val PARTIAL_FORMAT_VERSION = "identity-encoding-v1"

        /**
         * Um trava por arquivo de destino (compartilhada por todas as instancias): duas chamadas
         * para o mesmo destino nunca escrevem/renomeiam o mesmo `.part` ao mesmo tempo.
         */
        val locks = ConcurrentHashMap<String, Any>()
    }

    override fun download(url: String, destination: File, listener: DownloadProgressListener) {
        val lock = locks.computeIfAbsent(destination.absolutePath) { Any() }
        synchronized(lock) { downloadLocked(url, destination, listener) }
    }

    private fun downloadLocked(url: String, destination: File, listener: DownloadProgressListener) {
        if (control.isPaused()) throw DownloadPausedException()
        destination.parentFile?.mkdirs()
        val completeSource = File(destination.parentFile ?: File("."), destination.name + ".source")
        if (destination.isFile && destination.length() > 0L && completeSource.isFile && completeSource.readText() == url) {
            listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            return
        }

        val partial = File(destination.parentFile ?: File("."), destination.name + ".part")
        val partialSource = File(partial.parentFile ?: File("."), partial.name + ".source")
        // A partial produced before identity encoding was enforced may contain transparently
        // decompressed bytes. Its length is not a valid HTTP Range offset, so discard it once.
        val partialSourceValue = "$url\n$PARTIAL_FORMAT_VERSION"
        if (partial.exists() && (!partialSource.isFile || partialSource.readText() != partialSourceValue)) {
            partial.delete()
        }
        partialSource.writeText(partialSourceValue)

        var attempt = 0
        while (true) {
            if (control.isPaused()) throw DownloadPausedException()
            try {
                downloadAttempt(url, destination, partial, completeSource, partialSource, listener)
                return
            } catch (e: DownloadPausedException) {
                throw e
            } catch (e: DownloadRejectedException) {
                partialSource.delete()
                throw e
            } catch (e: IOException) {
                if (control.isPaused()) throw DownloadPausedException()
                if (attempt >= MAX_RETRIES) {
                    throw IOException(
                        "Falha ao descarregar ${destination.name} após ${MAX_RETRIES + 1} tentativas. " +
                            "Os bytes recebidos foram preservados para retomar na próxima tentativa. " +
                            "Último erro: ${e.message}",
                        e,
                    )
                }
                val delay = RETRY_BASE_DELAY_MS * (1L shl attempt.coerceAtMost(10))
                try {
                    Thread.sleep(delay)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Download interrompido enquanto aguardava nova tentativa.", interrupted)
                }
                attempt++
            }
        }
    }

    private fun downloadAttempt(
        url: String,
        destination: File,
        partial: File,
        completeSource: File,
        partialSource: File,
        listener: DownloadProgressListener,
    ) {
        var offset = partial.length()
        var connection: HttpURLConnection? = null
        try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            // Android HttpURLConnection requests gzip by default and transparently
            // decompresses the body. That breaks byte offsets when a download is
            // resumed with Range: the saved .part is decompressed, while the next
            // Range offset addresses the compressed representation on the server.
            // Keep the representation byte-for-byte stable for Content-Length,
            // Content-Range, retries and persisted partial downloads.
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Cache-Control", "no-transform")
            if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
            control.bind(connection)
            val code = connection.responseCode

            // A server/proxy must not transform a range-download response.
            // Do not silently save encoded bytes as though they were the original
            // archive; doing so creates a corrupt .part that cannot be resumed.
            val contentEncoding = connection.getHeaderField("Content-Encoding")?.trim()
            if (!contentEncoding.isNullOrEmpty() && !contentEncoding.equals("identity", ignoreCase = true)) {
                partial.delete()
                throw IOException(
                    "O servidor ignorou Accept-Encoding: identity e devolveu Content-Encoding='$contentEncoding'. " +
                        "Download interrompido para evitar corromper o pacote."
                )
            }

            if (code == 416 && offset > 0L) {
                val completeLength = connection.getHeaderField("Content-Range")?.substringAfter("*/")?.toLongOrNull()
                if (completeLength == offset) {
                    moveCompletedFile(partial, destination)
                    completeSource.writeText(url)
                    partialSource.delete()
                    listener.onProgress(DownloadProgress(offset, offset))
                    return
                }
                // Partial maior que o recurso remoto: descarta-a e tenta novamente do início.
                partial.delete()
                throw IOException("O servidor rejeitou o intervalo de retoma; a transferência será reiniciada.")
            }
            if (code in 400..499 && code != 408 && code != 429) throw DownloadRejectedException(code, url)
            if (code !in 200..299) throw IOException("Servidor respondeu HTTP $code para $url")

            val append = offset > 0L && code == HttpURLConnection.HTTP_PARTIAL
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val expectedStart = if (append) offset else 0L
                val contentRange = connection.getHeaderField("Content-Range")
                if (!RangeValidation.startsAt(contentRange, expectedStart)) {
                    // Nunca concatenar bytes de um intervalo diferente do pedido.
                    partial.delete()
                    throw IOException(
                        "Content-Range inesperado ('${contentRange ?: "ausente"}'); era esperado início no byte $expectedStart. " +
                            "O parcial foi descartado."
                    )
                }
            }
            if (offset > 0L && !append) {
                // O servidor ignorou Range e enviou 200: nunca anexar o corpo ao parcial antigo.
                partial.delete()
                offset = 0L
            }

            val responseLength = connection.contentLengthLong
            val rangeTotal = connection.getHeaderField("Content-Range")
                ?.substringAfterLast("/")
                ?.toLongOrNull()
            val totalBytes = when {
                rangeTotal != null -> rangeTotal
                responseLength >= 0L -> responseLength + offset
                else -> -1L
            }

            connection.inputStream.use { input ->
                FileOutputStream(partial, append).buffered().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var downloaded = offset
                    while (true) {
                        if (control.isPaused()) throw DownloadPausedException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        listener.onProgress(DownloadProgress(downloaded, totalBytes))
                    }
                    output.flush()
                }
            }
            if (totalBytes > 0L && partial.length() != totalBytes) {
                throw IOException(
                    "Download incompleto de ${destination.name}: ${partial.length()} de $totalBytes bytes. " +
                        "A transferência será retomada automaticamente.",
                )
            }
            if (partial.length() == 0L) throw IOException("O servidor devolveu um ficheiro vazio para ${destination.name}.")
            moveCompletedFile(partial, destination)
            completeSource.writeText(url)
            partialSource.delete()
        } catch (e: IOException) {
            if (control.isPaused()) throw DownloadPausedException()
            throw e
        } finally {
            connection?.let {
                control.unbind(it)
                it.disconnect()
            }
        }
    }

    private fun moveCompletedFile(partial: File, destination: File) {
        // Outra chamada ja pode ter finalizado este mesmo arquivo: nada a fazer.
        if (!partial.exists() && destination.isFile && destination.length() > 0L) return
        try {
            Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            // Alguns sistemas de arquivos do Android recusam o rename atomico; copiar e apagar funciona.
            try {
                partial.copyTo(destination, overwrite = true)
                partial.delete()
            } catch (copyError: IOException) {
                e.addSuppressed(copyError)
                throw IOException(
                    "Não foi possível finalizar ${destination.name}: ${e.javaClass.simpleName}: ${e.message} " +
                        "(parcial existe=${partial.exists()}, destino existe=${destination.exists()})",
                    e,
                )
            }
        }
    }
}

/** Extrai um arquivo compactado para um diretorio, preservando permissao de execucao. */
interface ArchiveExtractor {
    fun extract(archive: File, targetDir: File)
}

class ZipArchiveExtractor : ArchiveExtractor {
    override fun extract(archive: File, targetDir: File) {
        val canonicalRoot = targetDir.canonicalFile
        java.util.zip.ZipInputStream(archive.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                // Bloqueia zip-slip: nenhuma entrada pode resolver para fora do destino.
                val outFile = File(targetDir, entry.name)
                val canonicalOut = outFile.canonicalFile
                if (canonicalOut != canonicalRoot && !canonicalOut.path.startsWith(canonicalRoot.path + File.separator)) {
                    throw BuildEngineException("Entrada de ZIP recusada por sair do diretório de destino: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { zip.copyTo(it) }
                    // Binarios de toolchain (clang, ld, etc.) precisam ser executaveis.
                    outFile.setExecutable(true)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }
}

/**
 * [ToolchainInstaller] real: baixa um pacote de uma URL e extrai para o
 * diretorio esperado. Emite DOWNLOADING e EXTRACTING via [stageListener].
 *
 * @param flattenAfterExtract muitos pacotes de terceiros (tarballs de JDK) embrulham
 *   tudo numa unica pasta raiz versionada; quando true, acha esse caso com
 *   [DirectoryFlattener] apos extrair.
 */
class RemoteToolchainInstaller(
    private val downloadUrl: String,
    private val downloader: Downloader,
    private val extractor: ArchiveExtractor,
    private val flattenAfterExtract: Boolean = false,
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
) : ToolchainInstaller {

    override fun install(installRootDir: File) {
        val archiveFile = File(installRootDir.parentFile ?: installRootDir, "toolchain-download.tmp")
        var extracted = false
        try {
            stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
            downloader.download(downloadUrl, archiveFile, progressListener)

            stageListener.onStageChanged(ToolchainStage.EXTRACTING)
            try {
                extractor.extract(archiveFile, installRootDir)
                if (flattenAfterExtract) DirectoryFlattener.flattenSingleRoot(installRootDir)
                extracted = true
            } catch (e: Exception) {
                archiveFile.delete()
                File(archiveFile.parentFile, archiveFile.name + ".source").delete()
                throw e
            }
        } finally {
            if (extracted) {
                archiveFile.delete()
                File(archiveFile.parentFile, archiveFile.name + ".source").delete()
            }
        }
    }
}
