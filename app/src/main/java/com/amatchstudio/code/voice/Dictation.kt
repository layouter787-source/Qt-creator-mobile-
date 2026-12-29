package com.amatchstudio.code.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import com.amatchstudio.code.aiclient.AudioTranscriber
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Transcreve sons de 16 kHz. Usado só pela thread de transcrição. */
internal interface Recognizer {
    /** É barato o suficiente para mostrar a frase enquanto ela ainda está a ser dita. */
    val drafts: Boolean
    fun transcribe(samples: FloatArray): String
    fun cancel() {}
}

private class OnlineRecognizer(private val transcriber: AudioTranscriber) : Recognizer {
    override val drafts get() = false
    override fun transcribe(samples: FloatArray) = transcriber.transcribe(samples)
    override fun cancel() = transcriber.cancel()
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

    override val drafts get() = true

    override fun transcribe(samples: FloatArray): String {
        val stream = engine.createStream()
        try {
            stream.acceptWaveform(samples, 16_000)
            engine.decode(stream)
            return engine.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    fun release() = engine.release()
}

/**
 * O ditado do chat. O som entra numa thread, a transcrição corre noutra, e o texto chega em duas
 * partes: o que já está certo e a frase que ainda está a ser dita. Quem transcreve é a [VoiceSource].
 */
object Dictation {
    enum class Phase { IDLE, LOADING, LISTENING, FINISHING }

    data class State(
        val phase: Phase = Phase.IDLE,
        val transcript: Transcript = Transcript(),
        /** Volume recente, entre 0 e 1, do mais antigo para o mais novo. */
        val levels: List<Float> = emptyList(),
        val error: String? = null,
        /** O serviço da internet que está a receber a voz; vazio quando não há nenhum. */
        val service: String = "",
    )

    const val LEVELS = 48
    private const val BLOCK = 512
    /** Um microfone esquecido não fica a enviar som para sempre. */
    private const val FORGOTTEN_MS = 120_000L

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    internal interface Session {
        fun start()
        fun finish(callback: (String) -> Unit)
        fun cancel()
    }

    @Volatile private var session: Session? = null
    private val engineLock = Any()
    private var engine: PhraseRecognizer? = null
    private var engineKey = ""
    private var idleSince = 0L

    @Synchronized
    fun start(context: Context, language: String, source: VoiceSource) {
        if (session != null) return
        val app = context.applicationContext
        val provider = if (source == VoiceSource.ONLINE) VoiceSource.provider(app) else null
        if (source == VoiceSource.ONLINE && provider == null) { mutable.value = State(error = "Falta a chave do serviço de voz."); return }
        mutable.value = State(Phase.LOADING, service = provider?.name.orEmpty())
        val opened = when (source) {
            VoiceSource.ANDROID -> SystemDictation(app, language)
            VoiceSource.ONLINE -> MicrophoneSession(app) { OnlineRecognizer(AudioTranscriber(checkNotNull(provider), language)) }
            VoiceSource.OFFLINE -> MicrophoneSession(app) { engine(app, language) }
        }
        // Primeiro fica registada: o que ela publicar antes disso perdia-se.
        session = opened
        opened.start()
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

    internal fun publish(from: Session, change: (State) -> State) { if (session === from) mutable.update(change) }

    /** Fecha a sessão e entrega o texto a quem o pediu; sem pedido, ele fica no estado, com o erro. */
    internal fun close(from: Session, callback: ((String) -> Unit)?) {
        if (session !== from) return
        val text = mutable.value.transcript.full
        session = null
        mutable.update { State(error = it.error, transcript = if (callback == null) it.transcript else Transcript()) }
        callback?.invoke(text)
    }

    private class MicrophoneSession(private val context: Context, private val open: () -> Recognizer) : Session {
        private class Work(val samples: FloatArray, val final: Boolean)

        private val work = LinkedBlockingQueue<Work>()
        @Volatile private var listening = true
        @Volatile private var cancelled = false
        @Volatile private var captureDone = false
        /** A transcrição está livre: só então vale a pena pedir outro palpite da frase a meio. */
        @Volatile private var idle = true
        @Volatile private var onText: ((String) -> Unit)? = null

        @Volatile private var recognizer: Recognizer? = null
        @Volatile private var failure: String? = null
        /** Num telemóvel lento, os rascunhos atrasavam o texto certo. */
        @Volatile private var drafting = true
        private fun publish(change: (State) -> State) { if (!cancelled) publish(this, change) }

        override fun start() {
            Thread(::capture, "amatch-microphone").start()
            Thread(::recognize, "amatch-transcription").start()
        }

        override fun finish(callback: (String) -> Unit) {
            onText = callback
            listening = false
            publish { it.copy(phase = Phase.FINISHING, levels = emptyList()) }
        }

        override fun cancel() {
            cancelled = true
            listening = false
            // Fechar a ligação pode esperar pela rede, e isto é chamado pelo ecrã.
            recognizer?.let { Thread(it::cancel, "amatch-voice-cancel").start() }
        }

        /** O erro só aparece quando a sessão fecha: antes disso ainda pode haver frases ditas por transcrever. */
        private fun fail(message: String) {
            if (failure == null) failure = message
            listening = false
            publish { it.copy(phase = Phase.FINISHING, levels = emptyList()) }
        }

        // A permissão é pedida pelo ecrã antes de começar.
        @SuppressLint("MissingPermission")
        private fun capture() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            var record: AudioRecord? = null
            try {
                val minimum = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 32_000))
                check(record.state == AudioRecord.STATE_INITIALIZED) { "O microfone não está disponível. Outra aplicação pode estar a usá-lo." }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "O microfone não está disponível. Outra aplicação pode estar a usá-lo." }
                val tracker = PhraseTracker()
                val detector = VoiceDetector()
                var lastVoice = SystemClock.elapsedRealtime()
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
                    val volume = VoiceDetector.level(block)
                    peak = maxOf(peak, (volume * 9f).coerceAtMost(1f))
                    if (++blocks % 3 == 0) {
                        levels.addLast(peak)
                        if (levels.size > LEVELS) levels.removeFirst()
                        peak = 0f
                        val shown = levels.toList()
                        publish { it.copy(levels = shown) }
                    }
                    val voice = detector.isVoice(volume)
                    val now = SystemClock.elapsedRealtime()
                    if (voice) lastVoice = now else if (now - lastVoice > FORGOTTEN_MS) error("O ditado parou por não ouvir voz há dois minutos.")
                    val phrase = tracker.feed(block, voice)
                    if (phrase != null) {
                        idle = false
                        work.put(Work(phrase, true))
                        sent = 0
                    } else if (idle && drafting && recognizer?.drafts == true && tracker.length - sent >= 16_000 * 2 / 5) {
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
                captureDone = true
            }
        }

        private fun recognize() {
            try {
                synchronized(engineLock) {
                    val engine = open().also { recognizer = it }
                    publish { if (it.phase == Phase.LOADING) it.copy(phase = Phase.LISTENING) else it }
                    while (!cancelled) {
                        val next = work.poll(100, TimeUnit.MILLISECONDS) ?: if (captureDone && work.isEmpty()) break else continue
                        val began = SystemClock.elapsedRealtime()
                        val text = engine.transcribe(next.samples)
                        if (SystemClock.elapsedRealtime() - began > 2_000) drafting = false
                        publish { it.copy(transcript = if (next.final) it.transcript.commit(text) else it.transcript.copy(tentative = text)) }
                        if (work.isEmpty()) idle = true
                    }
                }
            } catch (failure: Throwable) {
                fail(if (failure is OutOfMemoryError) "Falta memória para o modelo de voz. Fecha outras aplicações e tenta outra vez." else if (failure is com.amatchstudio.code.aiclient.AiException) failure.message.orEmpty() else "O modelo de voz não abriu: ${failure.message}")
            }
            idleSince = SystemClock.elapsedRealtime()
            releaseLater()
            publish { it.copy(error = failure) }
            if (!cancelled) close(this, onText)
        }
    }

    private fun engine(context: Context, language: String): Recognizer {
        val model = checkNotNull(VoiceModels.forLanguage(context, language)) { "não há modelo para este idioma" }
        engine?.let { if (engineKey == model.id) return it else { it.release(); engine = null } }
        NativeVoice.load(context)
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        return PhraseRecognizer(VoiceModels.folder(context, model), threads).also { engine = it; engineKey = model.id }
    }

    /** O modelo ocupa muita memória: fica pronto para o próximo ditado, mas não para sempre. */
    private fun releaseLater() {
        Thread({
            Thread.sleep(90_000)
            if (session == null && SystemClock.elapsedRealtime() - idleSince >= 89_000) synchronized(engineLock) {
                if (session == null) { engine?.release(); engine = null }
            }
        }, "amatch-voice-release").apply { isDaemon = true }.start()
    }
}
