package com.qtcreatormobile.app.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Entrada de voz com resultados parciais fornecidos pelo serviço de reconhecimento do Android.
 * O reconhecimento pode usar serviço de rede conforme o dispositivo; offline é apenas preferência.
 */
class LiveSpeechInput(
    context: Context,
    private val onPartial: (String) -> Unit,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit,
) : AutoCloseable {
    private val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
    @Volatile private var closed = false
    private var fallbackAttempted = false
    private var activeLanguage = "pt-PT"

    init {
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (closed) return
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED && !fallbackAttempted && activeLanguage != "pt-BR") {
                    fallbackAttempted = true
                    activeLanguage = "pt-BR"
                    runCatching {
                        recognizer.cancel()
                        recognizer.startListening(recognitionIntent(activeLanguage))
                    }.onFailure { onError("O serviço de voz não conseguiu iniciar português do Brasil.") }
                    return
                }
                onError(errorMessage(error))
            }

            override fun onResults(results: Bundle?) {
                if (!closed) {
                    val text = bestResult(results)
                    if (text.isNullOrBlank()) onError("Não foi reconhecida fala.")
                    else onResult(text)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!closed) bestResult(partialResults)?.takeIf { it.isNotBlank() }?.let(onPartial)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
    }

    fun start(languageTag: String = "pt-PT") {
        check(!closed) { "A sessão de voz já foi fechada." }
        activeLanguage = languageTag
        fallbackAttempted = false
        recognizer.startListening(recognitionIntent(languageTag))
    }

    private fun recognitionIntent(languageTag: String): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Não força offline: alguns serviços não incluem pt-PT offline e devolvem erro 12.
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

    fun stop() {
        if (!closed) runCatching { recognizer.stopListening() }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { recognizer.cancel() }
        runCatching { recognizer.destroy() }
    }

    private fun bestResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Falha na captura de áudio."
        SpeechRecognizer.ERROR_CLIENT -> "O serviço de voz foi interrompido."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permissão de microfone insuficiente."
        SpeechRecognizer.ERROR_NETWORK -> "Falha de rede no reconhecimento de voz."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "O reconhecimento de voz excedeu o tempo de rede."
        SpeechRecognizer.ERROR_NO_MATCH -> "Não foi possível reconhecer a frase."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "O serviço de voz já está ocupado."
        SpeechRecognizer.ERROR_SERVER -> "O serviço de reconhecimento devolveu um erro."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Não foi detetada fala."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "O idioma pedido não é suportado pelo serviço de voz (erro 12)."
        else -> "Erro de reconhecimento de voz ($code)."
    }
}
