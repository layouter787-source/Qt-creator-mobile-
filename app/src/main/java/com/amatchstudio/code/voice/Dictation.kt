package com.amatchstudio.code.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Transcreve sons de 16 kHz com o modelo carregado. Usado só pela thread de transcrição. */
internal interface Recognizer {
    /** O texto de um trecho completo ou, se [final] for falso, o melhor palpite até agora. */
    fun transcribe(samples: FloatArray, final: Boolean): String
    fun release()
}

private class PhraseRecognizer(folder: File, threads: Int) : Recognizer {
    private val engine = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(16_000, 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig("$folder/encoder.int8.onnx", "$folder/decoder.int8.onnx", "$folder/joiner.int8.onnx"),
                tokens = "$folder/tokens.txt", modelType = "nemo_transducer", numThreads = threads,
            ),
        ),
    )

    override fun transcribe(samples: FloatArray, final: Boolean): String {
        val stream = engine.createStream()
        try {
            stream.acceptWaveform(samples, 16_000)
            engine.decode(stream)
            return engine.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    override fun release() = engine.release()
}

/** Recebe a frase inteira de cada vez, mas só entrega ao modelo o som que ele ainda não ouviu. */
private class StreamingRecognizer(folder: File, threads: Int, private val language: String) : Recognizer {
    private val engine = OnlineRecognizer(
        config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(16_000, 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig("$folder/encoder.int8.onnx", "$folder/decoder.int8.onnx", "$folder/joiner.int8.onnx"),
                tokens = "$folder/tokens.txt", numThreads = threads,
            ),
            enableEndpoint = false,
        ),
    )
    private var stream = open()
    private var heard = 0

    private fun open() = engine.createStream().also { it.setOption("language", language) }

    override fun transcribe(samples: FloatArray, final: Boolean): String {
        if (samples.size > heard) stream.acceptWaveform(samples.copyOfRange(heard, samples.size), 16_000)
        heard = samples.size
        if (final) {
            stream.acceptWaveform(FloatArray(24_000), 16_000)
            stream.inputFinished()
        }
        while (engine.isReady(stream)) engine.decode(stream)
        val text = engine.getResult(stream).text.trim()
        if (final) { stream.release(); stream = open(); heard = 0 }
        return text
    }

    override fun release() { stream.release(); engine.release() }
}

/**
 * O ditado do chat. O som entra numa thread, a transcrição corre noutra, e o texto chega em duas
 * partes: o que já está certo e a frase que ainda está a ser dita. Nada sai do telemóvel.
 */
object Dictation {
    enum class Phase { IDLE, LOADING, LISTENING, FINISHING }

    data class State(
        val phase: Phase = Phase.IDLE,
        val transcript: Transcript = Transcript(),
        /** Volume recente, entre 0 e 1, do mais antigo para o mais novo. */
        val levels: List<Float> = emptyList(),
        val error: String? = null,
    )

    const val LEVELS = 48
    private const val BLOCK = 512

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    @Volatile private var session: Session? = null
    private val engineLock = Any()
    private var engine: Recognizer? = null
    private var engineKey = ""
    private var idleSince = 0L

    @Synchronized
    fun start(context: Context, language: String) {
        if (session != null) return
        mutable.value = State(Phase.LOADING)
        session = Session(context.applicationContext, language).also { it.start() }
    }

    /** Para de ouvir, acaba a última frase e entrega o texto todo. */
    fun finish(onText: (String) -> Unit) { session?.finish(onText) ?: onText(mutable.value.transcript.full) }

    @Synchronized
    fun cancel() {
        session?.cancel()
        session = null
        mutable.value = State()
    }

    fun clearError() = mutable.update { it.copy(error = null) }

    private class Session(private val context: Context, private val language: String) {
        private class Work(val samples: FloatArray, val final: Boolean)

        private val work = LinkedBlockingQueue<Work>()
        @Volatile private var listening = true
        @Volatile private var cancelled = false
        @Volatile private var captureDone = false
        /** A transcrição está livre: só então vale a pena pedir outro palpite da frase a meio. */
        @Volatile private var idle = true
        @Volatile private var onText: ((String) -> Unit)? = null

        private fun live() = !cancelled && session === this
        private fun publish(change: (State) -> State) { if (live()) mutable.update(change) }

        fun start() {
            Thread(::capture, "amatch-microphone").start()
            Thread(::recognize, "amatch-transcription").start()
        }

        fun finish(callback: (String) -> Unit) {
            onText = callback
            listening = false
            publish { it.copy(phase = Phase.FINISHING, levels = emptyList()) }
        }

        fun cancel() { cancelled = true; listening = false }

        private fun fail(message: String) {
            publish { it.copy(error = message) }
            listening = false
        }

        // A permissão é pedida pelo ecrã antes de começar.
        @SuppressLint("MissingPermission")
        private fun capture() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            var record: AudioRecord? = null
            var vad: Vad? = null
            try {
                vad = Vad(
                    config = VadModelConfig(
                        sileroVadModelConfig = SileroVadModelConfig(model = VoiceModels.detector(context).path, threshold = 0.45f, minSilenceDuration = 0.1f, minSpeechDuration = 0.1f, windowSize = BLOCK, maxSpeechDuration = 60f),
                    ),
                )
                val minimum = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 32_000))
                check(record.state == AudioRecord.STATE_INITIALIZED) { "O microfone não está disponível. Outra aplicação pode estar a usá-lo." }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "O microfone não está disponível. Outra aplicação pode estar a usá-lo." }
                val tracker = PhraseTracker()
                val pcm = ShortArray(BLOCK)
                val levels = ArrayDeque<Float>()
                var blocks = 0
                var peak = 0f
                var sent = 0
                while (listening) {
                    var filled = 0
                    while (filled < BLOCK) {
                        val count = record.read(pcm, filled, BLOCK - filled)
                        check(count > 0) { "O microfone deixou de responder." }
                        filled += count
                    }
                    val block = FloatArray(BLOCK) { pcm[it] / 32768f }
                    val volume = sqrt(block.fold(0f) { sum, value -> sum + value * value } / BLOCK)
                    peak = maxOf(peak, (volume * 9f).coerceAtMost(1f))
                    if (++blocks % 3 == 0) {
                        levels.addLast(peak)
                        if (levels.size > LEVELS) levels.removeFirst()
                        peak = 0f
                        val shown = levels.toList()
                        publish { it.copy(levels = shown) }
                    }
                    vad.acceptWaveform(block)
                    val voice = vad.isSpeechDetected()
                    while (!vad.empty()) vad.pop()
                    val phrase = tracker.feed(block, voice)
                    if (phrase != null) {
                        idle = false
                        work.put(Work(phrase, true))
                        sent = 0
                    } else if (idle && tracker.length - sent >= 16_000 * 2 / 5) {
                        idle = false
                        sent = tracker.length
                        work.put(Work(tracker.snapshot(), false))
                    }
                }
                if (!cancelled) tracker.finish()?.let { work.put(Work(it, true)) }
            } catch (failure: Throwable) {
                fail(failure.message ?: "Não foi possível abrir o microfone.")
            } finally {
                runCatching { record?.stop() }
                record?.release()
                vad?.release()
                captureDone = true
            }
        }

        private fun recognize() {
            try {
                synchronized(engineLock) {
                    val recognizer = engine(context, language)
                    publish { if (it.phase == Phase.LOADING) it.copy(phase = Phase.LISTENING) else it }
                    while (!cancelled) {
                        val next = work.poll(100, TimeUnit.MILLISECONDS) ?: if (captureDone && work.isEmpty()) break else continue
                        val text = recognizer.transcribe(next.samples, next.final)
                        publish { it.copy(transcript = if (next.final) it.transcript.commit(text) else it.transcript.copy(tentative = text)) }
                        if (work.isEmpty()) idle = true
                    }
                    if (cancelled) recognizer.transcribe(FloatArray(1_600), true)
                }
            } catch (failure: Throwable) {
                fail(if (failure is OutOfMemoryError) "Falta memória para o modelo de voz. Fecha outras aplicações e tenta outra vez." else "O modelo de voz não abriu: ${failure.message}")
            }
            idleSince = SystemClock.elapsedRealtime()
            releaseLater()
            if (!live()) return
            val text = mutable.value.transcript.full
            val callback = onText
            session = null
            mutable.update { State(error = it.error, transcript = if (callback == null) it.transcript else Transcript()) }
            callback?.invoke(text)
        }
    }

    private fun engine(context: Context, language: String): Recognizer {
        val model = VoiceModels.forLanguage(language)
        val key = model.id + if (model.streaming) language else ""
        engine?.let { if (engineKey == key) return it else { it.release(); engine = null } }
        val folder = VoiceModels.folder(context, model)
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        return (if (model.streaming) StreamingRecognizer(folder, threads, language) else PhraseRecognizer(folder, threads)).also { engine = it; engineKey = key }
    }

    /** O modelo ocupa perto de 1 GB: fica pronto para o próximo ditado, mas não para sempre. */
    private fun releaseLater() {
        Thread({
            Thread.sleep(90_000)
            if (session == null && SystemClock.elapsedRealtime() - idleSince >= 89_000) synchronized(engineLock) {
                if (session == null) { engine?.release(); engine = null }
            }
        }, "amatch-voice-release").apply { isDaemon = true }.start()
    }
}
