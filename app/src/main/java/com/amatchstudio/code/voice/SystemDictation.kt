package com.amatchstudio.code.voice

import android.content.Context
import android.content.Intent
import android.os.Build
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
 *
 * A ligação ao serviço mantém-se de uma frase para a outra: abrir uma nova em cada pausa perdia palavras e
 * fazia alguns telemóveis desligarem-se (erro 11). Só se abre outra quando a que há falhou. Desde o Android 13
 * pede-se uma sessão contínua, que entrega cada frase sem parar de ouvir.
 */
internal class SystemDictation(private val context: Context, private val language: String) : Dictation.Session {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = true
    private var closed = false
    private var callback: ((String) -> Unit)? = null
    private var startedAt = 0L
    private var lastWords = SystemClock.elapsedRealtime()
    private var quickFailures = 0
    /** Quedas seguidas do serviço, sem nenhuma palavra entre elas. */
    private var drops = 0
    private var ears: Ears? = null
    /** Alguns serviços recusam a sessão contínua: nesses volta-se a uma frase de cada vez. */
    private var continuous = Build.VERSION.SDK_INT >= 33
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
            main.postDelayed({ end() }, 1_500)
        }
    }

    override fun cancel() { main.post { closed = true; release() } }

    private fun listen() {
        if (closed) return
        startedAt = SystemClock.elapsedRealtime()
        try {
            val current = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
                recognizer = it
                it.setRecognitionListener(Ears().also { fresh -> ears = fresh })
            }
            current.startListening(request())
        } catch (failure: Exception) {
            fail("O reconhecimento de voz do telemóvel não abriu: ${failure.message}")
        }
    }

    private fun request() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, SpokenTerms.serviceLanguage(language))
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        // Desde o Android 13; os serviços que não a conhecem ignoram-na.
        .putStringArrayListExtra("android.speech.extra.BIASING_STRINGS", ArrayList(SpokenTerms.ALL))
        .putExtra("android.speech.extra.ENABLE_FORMATTING", "latency")
        .apply {
            if (continuous) {
                putExtra("android.speech.extra.SEGMENTED_SESSION", RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000)
            }
        }

    private fun release() {
        ears = null
        recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        recognizer = null
    }

    private fun commit(text: String?) {
        if (!text.isNullOrBlank()) { lastWords = SystemClock.elapsedRealtime(); quickFailures = 0; drops = 0 }
        Dictation.publish(this) { it.copy(transcript = it.transcript.commit(text?.takeIf(String::isNotBlank) ?: it.transcript.tentative)) }
    }

    private fun next(wait: Long = 60) {
        if (closed) return
        when {
            !listening -> end()
            SystemClock.elapsedRealtime() - lastWords > 120_000 -> fail("O ditado parou por não ouvir voz há dois minutos.")
            else -> main.postDelayed({ if (listening) listen() }, wait)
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

    private fun best(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.let(SpokenTerms::best)

    /** Um por ligação: um aviso atrasado de uma ligação já fechada não pode mexer na seguinte. */
    private inner class Ears : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Dictation.publish(this@SystemDictation) { if (it.phase == Dictation.Phase.LOADING) it.copy(phase = Dictation.Phase.LISTENING) else it }

        override fun onRmsChanged(rmsdB: Float) {
            if (closed || !listening || ears !== this) return
            levels.addLast(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            if (levels.size > Dictation.LEVELS) levels.removeFirst()
            val shown = levels.toList()
            Dictation.publish(this@SystemDictation) { it.copy(levels = shown) }
        }

        override fun onPartialResults(results: Bundle?) {
            if (closed || ears !== this) return
            val text = best(results) ?: return
            lastWords = SystemClock.elapsedRealtime()
            Dictation.publish(this@SystemDictation) { it.copy(transcript = it.transcript.copy(tentative = text)) }
        }

        override fun onResults(results: Bundle?) {
            if (closed || ears !== this) return
            commit(best(results))
            next()
        }

        override fun onSegmentResults(results: Bundle) {
            if (closed || ears !== this) return
            commit(best(results))
        }

        override fun onEndOfSegmentedSession() {
            if (closed || ears !== this) return
            commit(null)
            next()
        }

        override fun onError(error: Int) {
            if (closed || ears !== this) return
            val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            val passing = silence || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT
            quickFailures = if (SystemClock.elapsedRealtime() - startedAt < 700) quickFailures + 1 else 0
            val dropped = error == SERVER_DISCONNECTED || error == TOO_MANY_REQUESTS
            if (!silence) continuous = false
            // Depois de um erro que não é só silêncio, a ligação já não é de confiança.
            if (!silence) release()
            when {
                !listening -> { commit(null); next() }
                dropped && ++drops <= MAX_DROPS -> { commit(null); next(300L * drops) }
                passing && quickFailures < 5 -> { commit(null); next(if (silence) 60 else 300) }
                else -> fail(
                    when (error) {
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "A voz do Android precisa de internet neste telemóvel."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "O serviço de voz do telemóvel não tem acesso ao microfone. Dá-lho nas definições do Android."
                        SpeechRecognizer.ERROR_AUDIO -> "O microfone não está disponível. Outra aplicação pode estar a usá-lo."
                        SERVER_DISCONNECTED, TOO_MANY_REQUESTS -> "O serviço de voz do telemóvel está sempre a desligar-se. Atualiza a aplicação Google ou escolhe outra voz nas definições."
                        12, 13 -> "A voz do Android não tem este idioma instalado."
                        else -> "O reconhecimento de voz do telemóvel falhou ($error)."
                    },
                )
            }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        // Constantes do Android 12.
        const val TOO_MANY_REQUESTS = 10
        const val SERVER_DISCONNECTED = 11
        const val MAX_DROPS = 6
    }
}
