package com.amatchstudio.code.i18n

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Traduz do inglês com o ML Kit, sem enviar os textos para fora do aparelho. */
class MachineTranslator private constructor(private val translator: Translator) : AutoCloseable {
    suspend fun download(allowMobileData: Boolean) {
        val conditions = DownloadConditions.Builder().apply { if (!allowMobileData) requireWifi() }.build()
        translator.downloadModelIfNeeded(conditions).await()
    }

    /** null quando a tradução perdeu alguma das partes variáveis e por isso não serve. */
    suspend fun translate(english: String): String? {
        var count = 0
        val marked = Regex.fromLiteral(TranslationBook.HOLE).replace(english) { "[${++count}]" }
        return restoreHoles(translator.translate(marked).await(), count)
    }

    override fun close() = translator.close()

    companion object {
        private var ready = false

        @Synchronized
        fun open(context: Context, language: String): MachineTranslator {
            // Só se inicia quando alguém usa um idioma traduzido.
            if (!ready) MlKit.initialize(context.applicationContext).also { ready = true }
            return MachineTranslator(
                Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(Languages.ENGLISH).setTargetLanguage(language).build()),
            )
        }

        private val MARK = Regex("\\[\\s*(\\d+)\\s*]")

        /** As partes variáveis têm de aparecer todas, uma vez cada e pela mesma ordem. */
        internal fun restoreHoles(text: String, count: Int): String? {
            val found = MARK.findAll(text).map { it.groupValues[1].toInt() }.toList()
            return if (found == (1..count).toList()) MARK.replace(text, TranslationBook.HOLE) else null
        }

        private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { continuation.resume(it) }
            addOnFailureListener { continuation.resumeWithException(it) }
            addOnCanceledListener { continuation.cancel() }
        }
    }
}
