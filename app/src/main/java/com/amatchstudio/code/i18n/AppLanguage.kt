package com.amatchstudio.code.i18n

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Para que lado se lê a interface. O código e o terminal são sempre da esquerda para a direita. */
enum class InterfaceDirection(val title: String) {
    BY_LANGUAGE("Padrão, pela língua"),
    LEFT_TO_RIGHT("Esquerda para a direita"),
    RIGHT_TO_LEFT("Direita para a esquerda");

    fun isRightToLeft(language: String): Boolean = when (this) {
        BY_LANGUAGE -> Languages.isRightToLeft(language)
        LEFT_TO_RIGHT -> false
        RIGHT_TO_LEFT -> true
    }
}

/** Em que ponto está a tradução automática. */
sealed interface TranslationStatus {
    data object Ready : TranslationStatus
    data object WaitingForWifi : TranslationStatus
    data object Downloading : TranslationStatus
    data class Translating(val percent: Int) : TranslationStatus
    data class Failed(val message: String) : TranslationStatus
}

/**
 * O idioma da interface. Sem escolha da pessoa, segue o do telemóvel.
 *
 * Os textos estão no código em português; [tr] troca-os quando chegam ao ecrã. O inglês vem na app e os outros
 * idiomas são traduzidos do inglês no aparelho, uma única vez, e guardados.
 */
@SuppressLint("StaticFieldLeak") // Guarda o contexto da aplicação, que vive tanto como o processo.
object AppLanguage {
    private lateinit var context: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var phoneLanguages: List<Locale> = emptyList()
    private val cache = LruCache<String, String>(2_000)

    /** null: automático. */
// Nome novo de propósito: toda a gente volta à direção padrão com esta versão e escolhe outra se quiser.
    private const val DIRECTION = "interface_direction"

    var choice by mutableStateOf<String?>(null)
        private set
    /** A direção escolhida pela pessoa; [InterfaceDirection.BY_LANGUAGE] até ela escolher. */
    var direction by mutableStateOf(InterfaceDirection.BY_LANGUAGE)
        private set
    val isRightToLeft: Boolean get() = direction.isRightToLeft(current)
    var current by mutableStateOf(Languages.ORIGINAL)
        private set
    /** O idioma do telemóvel que a app sabe mostrar; null se não há nenhum. */
    var detected by mutableStateOf<String?>(Languages.ORIGINAL)
        private set
    var status by mutableStateOf<TranslationStatus>(TranslationStatus.Ready)
        private set
    private var book by mutableStateOf<TranslationBook?>(null)

    private val prefs get() = context.getSharedPreferences("language", Context.MODE_PRIVATE)

    fun start(application: Context) {
        context = application.applicationContext
        choice = prefs.getString("choice", null)?.takeIf { it in Languages.all }
        direction = InterfaceDirection.entries.firstOrNull { it.name == prefs.getString(DIRECTION, null) } ?: InterfaceDirection.BY_LANGUAGE
        phoneChanged()
    }

    fun chooseDirection(value: InterfaceDirection) {
        direction = value
        prefs.edit().putString(DIRECTION, value.name).apply()
    }

    /** Volta a ver o idioma do telemóvel, que pode ter mudado com a app aberta. */
    fun phoneChanged() {
        val locales = Resources.getSystem().configuration.locales
        val now = (0 until locales.size()).map(locales::get)
        if (now == phoneLanguages) return
        phoneLanguages = now
        detected = Languages.detect(now)
        apply(allowMobileData = false)
    }

    /** O idioma do ditado, com a região do telemóvel quando é o mesmo ("pt-AO", "en-GB"). */
    fun speechTag(): String = phoneLanguages.firstOrNull { it.language == current }?.toLanguageTag() ?: if (current == Languages.ORIGINAL) "pt-PT" else current

    /**
     * Um idioma que se lê ao contrário do anterior traz a sua direção com ele. Entre idiomas do mesmo
     * sentido, a direção fica como estava.
     */
    fun choose(tag: String?) {
        val next = tag ?: detected ?: Languages.ENGLISH
        if (Languages.isRightToLeft(next) != Languages.isRightToLeft(current)) chooseDirection(InterfaceDirection.BY_LANGUAGE)
        choice = tag
        prefs.edit().putString("choice", tag).apply()
        // Quem escolhe um idioma está a pedir o download.
        apply(allowMobileData = tag != null)
    }

    fun downloadNow() = apply(allowMobileData = true)

    private fun apply(allowMobileData: Boolean) {
        job?.cancel()
        current = choice ?: detected ?: Languages.ENGLISH
        status = TranslationStatus.Ready
        if (current == Languages.ORIGINAL) return use(null)
        val language = current
        val source = asset("i18n/en.tsv")
        val english = TranslationBook.parse(source)
        if (!Languages.isMachineTranslated(language)) return use(english)

        // Os textos mais vistos têm uma tradução própria nas línguas mais faladas; o resto é automático.
        val table = asset("i18n/core.tsv")
        val reviewed = TranslationBook.reviewed(table, language)
        val fixed = english.mapNotNull { (original, text) -> reviewed[text]?.let { original to it } }.toMap()

        // O nome leva a versão do catálogo: textos novos obrigam a traduzir de novo.
        val folder = File(context.filesDir, "i18n")
        val file = File(folder, "$language-${Integer.toHexString((source + table).hashCode())}.tsv")
        val saved = if (file.isFile) runCatching { TranslationBook.parse(file.readText()) }.getOrDefault(fixed) else fixed
        use(english + saved)
        if (saved.size == english.size) return
        job = scope.launch { translate(language, english, saved, file, allowMobileData) }
    }

    private fun asset(name: String) = context.assets.open(name).use { it.readBytes().decodeToString() }

    private suspend fun translate(language: String, english: Map<String, String>, saved: Map<String, String>, file: File, allowMobileData: Boolean) {
        try {
            MachineTranslator.open(context, language).use { translator ->
                status = if (allowMobileData) TranslationStatus.Downloading else TranslationStatus.WaitingForWifi
                translator.download(allowMobileData)
                status = TranslationStatus.Translating(saved.size * 100 / english.size)
                val done = LinkedHashMap(saved)
                // Os textos curtos primeiro: são os botões e os títulos, o que mais se vê.
                english.entries.filter { it.key !in saved }.sortedBy { it.value.length }.forEach { (original, text) ->
                    // Sem uma tradução que sirva fica o inglês.
                    done[original] = translator.translate(text) ?: text
                    if (done.size % 40 == 0) {
                        status = TranslationStatus.Translating(done.size * 100 / english.size)
                        save(file, done)
                        use(english + done)
                    }
                }
                save(file, done)
                file.parentFile?.listFiles()?.filter { it.name.startsWith("$language-") && it != file }?.forEach(File::delete)
                use(done)
                status = TranslationStatus.Ready
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            status = TranslationStatus.Failed(error.message ?: error.javaClass.simpleName)
        }
    }

    private fun save(file: File, entries: Map<String, String>) {
        file.parentFile?.mkdirs()
        val temporary = File(file.path + ".new")
        temporary.writeText(TranslationBook.format(entries))
        temporary.renameTo(file)
    }

    private fun use(entries: Map<String, String>?) {
        val next = entries?.let(::TranslationBook)
        synchronized(cache) {
            cache.evictAll()
            book = next
        }
    }

    internal fun translate(text: String): String {
        val active = book ?: return text
        cache.get(text)?.let { return it }
        val result = active.find(text) ?: text
        synchronized(cache) { if (book === active) cache.put(text, result) }
        return result
    }
}

/** [text] no idioma da interface. Um texto desconhecido fica como está. */
fun tr(text: String): String = AppLanguage.translate(text)
