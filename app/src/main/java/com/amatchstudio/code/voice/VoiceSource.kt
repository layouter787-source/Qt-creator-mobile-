package com.amatchstudio.code.voice

import android.content.Context
import android.speech.SpeechRecognizer
import com.amatchstudio.code.ai.AiSettingsStore
import com.amatchstudio.code.aiclient.AudioTranscriber
import com.amatchstudio.code.aiclient.ProviderConfig

/** Quem transforma a voz em texto. */
enum class VoiceSource(val label: String, val detail: String) {
    ONLINE("Pela internet", "O mais certeiro, sem descarregar nada. Usa a tua chave da OpenAI ou da Groq, e a voz é enviada para esse serviço."),
    ANDROID("Voz do Android", "Funciona logo, sem chave. A qualidade depende do teu telemóvel, e a voz pode passar pelo serviço dele."),
    OFFLINE("Sem internet", "A voz nunca sai do telemóvel. Descarrega um modelo só para português, que ainda falha em termos de programação.");

    /** null quando está pronto; senão, o que falta. */
    fun missing(context: Context, language: String): String? = when (this) {
        ONLINE -> if (provider(context) == null) "Junta uma chave da OpenAI ou da Groq em Provedores de IA." else null
        ANDROID -> if (SpeechRecognizer.isRecognitionAvailable(context)) null else "Este telemóvel não tem reconhecimento de voz instalado."
        OFFLINE -> {
            val model = VoiceModels.forLanguage(context, language)
            if (model == null || !NativeVoice.supported) "Ainda não existe para este idioma ou telemóvel." else if (VoiceModels.isInstalled(context, model)) null else "Falta descarregar o modelo."
        }
    }

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("voice", Context.MODE_PRIVATE)

        /** O provedor em uso tem prioridade; depois, qualquer outro que saiba transcrever. */
        fun provider(context: Context): ProviderConfig? {
            val store = AiSettingsStore(context)
            val able = store.load().filter { AudioTranscriber.modelFor(it) != null }
            return able.firstOrNull { it.id == store.activeId } ?: able.firstOrNull()
        }

        fun chosen(context: Context): VoiceSource? = prefs(context).getString("source", null)?.let { name -> entries.firstOrNull { it.name == name } }
        fun choose(context: Context, source: VoiceSource) = prefs(context).edit().putString("source", source.name).apply()

        /** A escolha da pessoa ou, sem escolha, a melhor que já está pronta. null se nada estiver pronto. */
        fun ready(context: Context, language: String): VoiceSource? =
            pick(chosen(context)) { it.missing(context, language) == null }

        internal fun pick(chosen: VoiceSource?, ready: (VoiceSource) -> Boolean): VoiceSource? =
            if (chosen != null) chosen.takeIf(ready) else listOf(ONLINE, OFFLINE, ANDROID).firstOrNull(ready)
    }
}
