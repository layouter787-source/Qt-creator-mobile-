package com.amatchstudio.code.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * O reconhecimento que vem com o telemóvel, com o nosso ecrã. Ele acaba em cada pausa; aqui recomeça
 * sozinho, para se poder ditar um texto longo de seguida. O Android obriga a usá-lo na thread principal.
 */
internal class SystemDictation(private val context: Context, private val language: String) : Dictation.Session, RecognitionListener {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = true
    private var closed = false
    private var callback: ((String) -> Unit)? = null
    private var startedAt = 0L
    private var lastWords = SystemClock.elapsedRealtime()
    private var quickFailures = 0
    private val levels = ArrayDeque<Float>()

    override fun start() { main.post { listen() } }

    override fun finish(callback: (String) -> Unit) {
        main.post {
            if (closed) return@post
            this.callback = callback
            listening = false
            Dictation.publish(this) { it.copy(phase = Dictation.Phase.FINISHING, levels = emptyList()) }
            runCatching { recognizer?.stopListening() }
            // Alguns telemóveis nunca respondem depois de parar: o texto já visto é entregue na mesma.
            main.postDelayed({ end() }, 2_500)
        }
    }

    override fun cancel() { main.post { closed = true; release() } }

    private fun listen() {
        if (closed) return
        release()
        startedAt = SystemClock.elapsedRealtime()
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).also {
                it.setRecognitionListener(this)
                it.startListening(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
                )
            }
        } catch (failure: Exception) {
            fail("O reconhecimento de voz do telemóvel não abriu: ${failure.message}")
        }
    }

    private fun release() {
        recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        recognizer = null
    }

    private fun commit(text: String?) {
        if (!text.isNullOrBlank()) { lastWords = SystemClock.elapsedRealtime(); quickFailures = 0 }
        Dictation.publish(this) { it.copy(transcript = it.transcript.commit(text?.takeIf(String::isNotBlank) ?: it.transcript.tentative)) }
    }

    private fun next() {
        if (closed) return
        when {
            !listening -> end()
            SystemClock.elapsedRealtime() - lastWords > 120_000 -> fail("O ditado parou por não ouvir voz há dois minutos.")
            else -> main.postDelayed({ if (listening) listen() }, 60)
        }
    }

    private fun end() {
        if (closed) return
        closed = true
        release()
        Dictation.publish(this) { it.copy(transcript = it.transcript.commit(it.transcript.tentative)) }
        Dictation.close(this, callback)
    }

    private fun fail(message: String) {
        Dictation.publish(this) { it.copy(error = message) }
        end()
    }

    override fun onReadyForSpeech(params: Bundle?) = Dictation.publish(this) { if (it.phase == Dictation.Phase.LOADING) it.copy(phase = Dictation.Phase.LISTENING) else it }

    override fun onRmsChanged(rmsdB: Float) {
        if (closed || !listening) return
        levels.addLast(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
        if (levels.size > Dictation.LEVELS) levels.removeFirst()
        val shown = levels.toList()
        Dictation.publish(this) { it.copy(levels = shown) }
    }

    override fun onPartialResults(results: Bundle?) {
        val text = best(results) ?: return
        lastWords = SystemClock.elapsedRealtime()
        if (!closed) Dictation.publish(this) { it.copy(transcript = it.transcript.copy(tentative = text)) }
    }

    override fun onResults(results: Bundle?) {
        if (closed) return
        commit(best(results))
        next()
    }

    override fun onError(error: Int) {
        if (closed) return
        val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        val passing = silence || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT
        quickFailures = if (SystemClock.elapsedRealtime() - startedAt < 700) quickFailures + 1 else 0
        when {
            !listening || (passing && quickFailures < 5) -> { commit(null); next() }
            else -> fail(
                when (error) {
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "A voz do Android precisa de internet neste telemóvel."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "O serviço de voz do telemóvel não tem acesso ao microfone. Dá-lho nas definições do Android."
                    SpeechRecognizer.ERROR_AUDIO -> "O microfone não está disponível. Outra aplicação pode estar a usá-lo."
                    12, 13 -> "A voz do Android não tem este idioma instalado."
                    else -> "O reconhecimento de voz do telemóvel falhou ($error)."
                },
            )
        }
    }

    private fun best(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()

    override fun onBeginningOfSpeech() = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}
