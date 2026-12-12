package com.qtcreatormobile.app.ide

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Fontes disponíveis no editor; a fonte escolhida é armazenada como uma preferência estável. */
enum class EditorFont(val key: String, val label: String) {
    JETBRAINS_MONO("jetbrains_mono", "JetBrains Mono"),
    SYSTEM("system", "Sistema");

    companion object {
        fun fromKey(key: String?): EditorFont =
            values().firstOrNull { it.key == key } ?: JETBRAINS_MONO
    }
}

/** Preferencias do editor. */
data class EditorSettings(
    val fontSizeSp: Float = 17f,
    val fontFamily: EditorFont = EditorFont.JETBRAINS_MONO,
    val wordWrap: Boolean = false,
    val lineNumbers: Boolean = true,
    val tabSize: Int = 4,
    val autoSave: Boolean = true,
    /** Desligar usa um editor sem realce de sintaxe (modo seguro). */
    val syntaxHighlight: Boolean = true,
)

/** Guarda as preferencias em SharedPreferences e expoe o valor atual como fluxo. */
class IdeSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ide-settings", Context.MODE_PRIVATE)

    private val _editor = MutableStateFlow(loadEditor())
    val editor: StateFlow<EditorSettings> = _editor.asStateFlow()

    private val _appearance: MutableStateFlow<AppearanceSettings> = MutableStateFlow(loadAppearance())
    val appearance: StateFlow<AppearanceSettings> = _appearance.asStateFlow()

    private fun loadAppearance(): AppearanceSettings = AppearanceSettings(
        accent = prefs.getInt("accent", DefaultAccentArgb),
        amoled = prefs.getBoolean("amoled", false),
    )

    private fun loadEditor(): EditorSettings = EditorSettings(
        fontSizeSp = prefs.getFloat("font_size", 17f).coerceIn(12f, 24f),
        fontFamily = EditorFont.fromKey(prefs.getString("font_family", EditorFont.JETBRAINS_MONO.key)),
        wordWrap = prefs.getBoolean("word_wrap", false),
        lineNumbers = prefs.getBoolean("line_numbers", true),
        tabSize = prefs.getInt("tab_size", 4).coerceIn(2, 8),
        autoSave = prefs.getBoolean("auto_save", true),
        syntaxHighlight = prefs.getBoolean("syntax_highlight", true),
    )

    fun update(transform: (EditorSettings) -> EditorSettings) {
        val next = transform(_editor.value)
        _editor.value = next
        prefs.edit()
            .putFloat("font_size", next.fontSizeSp)
            .putString("font_family", next.fontFamily.key)
            .putBoolean("word_wrap", next.wordWrap)
            .putBoolean("line_numbers", next.lineNumbers)
            .putInt("tab_size", next.tabSize)
            .putBoolean("auto_save", next.autoSave)
            .putBoolean("syntax_highlight", next.syntaxHighlight)
            .apply()
    }

    fun updateAppearance(transform: (AppearanceSettings) -> AppearanceSettings) {
        val next = transform(_appearance.value)
        _appearance.value = next
        prefs.edit().putInt("accent", next.accent).putBoolean("amoled", next.amoled).apply()
    }
}
