package com.amatchstudio.code.voice

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Um modelo de transcrição, descarregado uma vez e usado sem rede. */
class VoiceModel(
    val id: String,
    val archive: String,
    val archiveBytes: Long,
    val installedBytes: Long,
    /** null quando o ficheiro é republicado pelo projeto: aí valem o CRC do bzip2 e a lista de ficheiros. */
    val sha256: String?,
    val files: List<String>,
    /** Escreve à medida que ouve, em vez de transcrever frase a frase. */
    val streaming: Boolean,
)

object VoiceModels {
    private const val RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
    private const val VAD_SHA = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

    /** O mais certeiro nos testes em português: transcreve cada frase inteira e põe a pontuação. */
    val EUROPEAN = VoiceModel(
        "parakeet-v3", "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2", 488_140_948, 672_000_000, null,
        listOf("encoder.int8.onnx", "encoder.int8.weights", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"), streaming = false,
    )
    private val europeanLanguages = setOf(
        "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "ru", "sk", "sl", "es", "sv", "uk",
    )
    val WORLD = VoiceModel(
        "nemotron-3.5", "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-1120ms-int8-2026-06-11.tar.bz2", 475_276_334, 690_000_000,
        "adbdd5e9fef87300c37cebfcfc4f1ebe56845c860c8a760af0a1dd65ce9beed3",
        listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"), streaming = true,
    )

    fun forLanguage(tag: String): VoiceModel = if (tag.substringBefore('-').lowercase() in europeanLanguages) EUROPEAN else WORLD

    fun folder(context: Context, model: VoiceModel) = File(context.filesDir, "voice/${model.id}")
    fun detector(context: Context) = File(context.filesDir, "voice/silero_vad.onnx")
    fun isInstalled(context: Context, model: VoiceModel) = File(folder(context, model), ".complete").isFile && detector(context).isFile

    fun remove(context: Context, model: VoiceModel) {
        cancelDownload()
        folder(context, model).deleteRecursively()
        progress.value = null
    }

    /** Com menos memória do que isto, o Android fecha outras apps ou esta a meio do ditado. */
    fun hasEnoughMemory(context: Context): Boolean {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.totalMem >= 3_600_000_000
    }

    /** [fraction] entre 0 e 1, ou [error]. null quando nada está a ser descarregado. */
    data class Progress(val model: VoiceModel, val fraction: Float, val extracting: Boolean = false, val error: String? = null)

    val progress = MutableStateFlow<Progress?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** Continua mesmo que o ecrã se feche, e recomeça de onde ficou se a rede cair. */
    @Synchronized
    fun download(context: Context, model: VoiceModel) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        progress.value = Progress(model, 0f)
        job = scope.launch {
            try {
                install(app, model)
                progress.value = null
            } catch (cancelled: CancellationException) {
                progress.value = null
                throw cancelled
            } catch (failure: Exception) {
                progress.value = Progress(model, 0f, error = failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    @Synchronized
    fun cancelDownload() { job?.cancel(); job = null }

    private suspend fun install(context: Context, model: VoiceModel) {
        val base = File(context.filesDir, "voice").apply { mkdirs() }
        val detector = detector(context)
        if (!detector.isFile) {
            val part = File(base, "silero_vad.part")
            fetch(RELEASE + "silero_vad.onnx", part) {}
            if (sha256(part) != VAD_SHA) { part.delete(); throw IOException("O detetor de voz chegou danificado. Tenta outra vez.") }
            part.renameTo(detector)
        }
        val archive = File(base, model.archive)
        val missing = model.installedBytes + model.archiveBytes - archive.length()
        if (base.usableSpace < missing) throw IOException("Falta espaço no telemóvel: são precisos ${missing / 1_000_000} MB livres durante a instalação.")
        fetch(RELEASE + model.archive, archive) { progress.value = Progress(model, it) }
        if (model.sha256 != null && sha256(archive) != model.sha256) { archive.delete(); throw IOException("O modelo de voz chegou danificado. Tenta outra vez.") }

        progress.value = Progress(model, 0f, extracting = true)
        val staged = File(base, model.id + ".new").apply { deleteRecursively(); mkdirs() }
        try {
            val total = archive.length().toFloat()
            var consumed = 0L
            val counted = object : java.io.FilterInputStream(archive.inputStream().buffered(1 shl 16)) {
                override fun read(): Int = super.read().also { if (it >= 0) consumed++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) consumed += it }
            }
            TarArchiveInputStream(BZip2CompressorInputStream(counted, true)).use { tar ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val entry = tar.nextEntry ?: break
                    // Só interessam ficheiros conhecidos, pelo nome: nada no arquivo escolhe onde se escreve.
                    val name = entry.name.substringAfterLast('/')
                    if (!entry.isFile || name !in model.files || "/test_wavs/" in entry.name) continue
                    File(staged, name).outputStream().use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = tar.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            progress.value = Progress(model, consumed / total, extracting = true)
                        }
                    }
                }
            }
            val absent = model.files.filterNot { File(staged, it).length() > 0 }
            if (absent.isNotEmpty()) throw IOException("O modelo de voz veio incompleto: falta ${absent.joinToString()}.")
            File(staged, ".complete").writeText(model.archive)
            val target = folder(context, model)
            target.deleteRecursively()
            if (!staged.renameTo(target)) throw IOException("Não foi possível guardar o modelo de voz.")
            archive.delete()
        } catch (failure: IOException) {
            // Um arquivo corrompido não melhora por ser aberto outra vez.
            if (base.usableSpace > 50_000_000) archive.delete()
            throw failure
        } finally {
            staged.deleteRecursively()
        }
    }

    private suspend fun fetch(address: String, target: File, onProgress: (Float) -> Unit) {
        var attempt = 0
        while (true) {
            val before = target.length()
            try {
                fetchOnce(address, target, onProgress)
                return
            } catch (failure: IOException) {
                // Enquanto avança, uma rede que cai muitas vezes não é razão para desistir.
                attempt = if (target.length() > before) 1 else attempt + 1
                if (attempt > 4) throw IOException("A transferência parou: ${failure.message}. O que já chegou fica guardado; tenta outra vez.", failure)
                kotlinx.coroutines.delay(1_500L * attempt)
            }
        }
    }

    private suspend fun fetchOnce(address: String, target: File, onProgress: (Float) -> Unit) {
        val start = target.length()
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        if (start > 0) connection.setRequestProperty("Range", "bytes=$start-")
        try {
            val code = connection.responseCode
            if (code == 416) return
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            val resumed = code == 206
            var done = if (resumed) start else 0L
            val total = connection.contentLengthLong.takeIf { it > 0 }?.plus(done)
            connection.inputStream.use { input ->
                java.io.FileOutputStream(target, resumed).use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        done += count
                        total?.let { onProgress(done.toFloat() / it) }
                    }
                }
            }
            if (total != null && done < total) throw IOException("ligação interrompida")
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
