package com.amatchstudio.code.ide

data class SyntaxThemePreset(
    val id: String,
    val name: String,
    val background: Int,
    val gutterBackground: Int,
    val statusBackground: Int,
    val foreground: Int,
    val muted: Int,
    val keyword: Int,
    val type: Int,
    val function: Int,
    val variable: Int,
    val constant: Int,
    val number: Int,
    val string: Int,
    val comment: Int,
    val docTag: Int,
    val todo: Int,
    val annotation: Int,
    val tag: Int,
    val attribute: Int,
    val error: Int,
    val currentLine: Int,
    val bracket: Int,
)

private fun color(value: Long) = value.toInt()

val SyntaxThemePresets: List<SyntaxThemePreset> = listOf(
    SyntaxThemePreset("amatch", "AMATCH", color(0xFF0C1220), color(0xFF0C1220), color(0xFF131B2C), color(0xFFE3EAF7), color(0xFF7384A3), color(0xFFFF9E6B), color(0xFF6FD6C4), color(0xFF7CC4FF), color(0xFFE3EAF7), color(0xFFC9A6FF), color(0xFFFFD27A), color(0xFFA9DC8A), color(0xFF7486A3), color(0xFF6FD6C4), color(0xFFFFCB57), color(0xFFC9A6FF), color(0xFFFF9E6B), color(0xFF7CC4FF), color(0xFFFF6F85), color(0x147CC4FF), color(0x557CC4FF)),
    SyntaxThemePreset("dark_plus", "Dark+", color(0xFF1E1E1E), color(0xFF252526), color(0xFF007ACC), color(0xFFD4D4D4), color(0xFF858585), color(0xFF569CD6), color(0xFF4EC9B0), color(0xFFDCDCAA), color(0xFF9CDCFE), color(0xFF4FC1FF), color(0xFFB5CEA8), color(0xFFCE9178), color(0xFF6A9955), color(0xFF4EC9B0), color(0xFFFFCC66), color(0xFFC586C0), color(0xFF569CD6), color(0xFF9CDCFE), color(0xFFF48771), color(0x183B6EA8), color(0x663B6EA8)),
    SyntaxThemePreset("light_plus", "Light+", color(0xFFFFFFFF), color(0xFFF3F3F3), color(0xFF007ACC), color(0xFF1E1E1E), color(0xFF6A737D), color(0xFF0000FF), color(0xFF267F99), color(0xFF795E26), color(0xFF001080), color(0xFF0070C1), color(0xFF098658), color(0xFFA31515), color(0xFF008000), color(0xFF267F99), color(0xFF9A6700), color(0xFFAF00DB), color(0xFF800000), color(0xFF0451A5), color(0xFFCD3131), color(0x18007ACC), color(0x44007ACC)),
    SyntaxThemePreset("monokai", "Monokai", color(0xFF272822), color(0xFF1E1F1C), color(0xFF75715E), color(0xFFF8F8F2), color(0xFF75715E), color(0xFFF92672), color(0xFFA6E22E), color(0xFFA6E22E), color(0xFFF8F8F2), color(0xFFAE81FF), color(0xFFAE81FF), color(0xFFE6DB74), color(0xFF75715E), color(0xFF66D9EF), color(0xFFE6DB74), color(0xFFFD971F), color(0xFFF92672), color(0xFFA6E22E), color(0xFFF92672), color(0x1AA6E22E), color(0x66A6E22E)),
    SyntaxThemePreset("dracula", "Dracula", color(0xFF282A36), color(0xFF21222C), color(0xFF44475A), color(0xFFF8F8F2), color(0xFF6272A4), color(0xFFFF79C6), color(0xFF8BE9FD), color(0xFF50FA7B), color(0xFFF8F8F2), color(0xFFBD93F9), color(0xFFBD93F9), color(0xFFF1FA8C), color(0xFF6272A4), color(0xFF8BE9FD), color(0xFFF1FA8C), color(0xFFFF79C6), color(0xFFFF79C6), color(0xFF8BE9FD), color(0xFFFF5555), color(0x224B5068), color(0x664B5068)),
    SyntaxThemePreset("one_dark", "One Dark", color(0xFF282C34), color(0xFF21252B), color(0xFF21252B), color(0xFFABB2BF), color(0xFF5C6370), color(0xFFC678DD), color(0xFFE5C07B), color(0xFF61AFEF), color(0xFFE06C75), color(0xFFD19A66), color(0xFFD19A66), color(0xFF98C379), color(0xFF5C6370), color(0xFF56B6C2), color(0xFFE5C07B), color(0xFFC678DD), color(0xFFE06C75), color(0xFFD19A66), color(0xFFE06C75), color(0x1A61AFEF), color(0x6661AFEF)),
    SyntaxThemePreset("solarized", "Solarized", color(0xFF002B36), color(0xFF073642), color(0xFF073642), color(0xFF839496), color(0xFF586E75), color(0xFF859900), color(0xFF268BD2), color(0xFFB58900), color(0xFF839496), color(0xFFD33682), color(0xFFD33682), color(0xFF2AA198), color(0xFF586E75), color(0xFF2AA198), color(0xFFCB4B16), color(0xFFB58900), color(0xFF268BD2), color(0xFF93A1A1), color(0xFFDC322F), color(0x1A268BD2), color(0x66268BD2)),
    SyntaxThemePreset("github_dark", "GitHub Dark", color(0xFF0D1117), color(0xFF161B22), color(0xFF161B22), color(0xFFE6EDF3), color(0xFF8B949E), color(0xFFFF7B72), color(0xFFFFA657), color(0xFFD2A8FF), color(0xFFE6EDF3), color(0xFF79C0FF), color(0xFF79C0FF), color(0xFFA5D6FF), color(0xFF8B949E), color(0xFFA5D6FF), color(0xFFD29922), color(0xFFD2A8FF), color(0xFF7EE787), color(0xFF79C0FF), color(0xFFFF7B72), color(0x1A388BFD), color(0x66388BFD)),
)

/** O realce do código usa o fundo e a cor de destaque escolhidos em Aparência. */
const val SYNTAX_FOLLOWS_APP = "app"

/** O identificador leva a aparência consigo, para o editor saber quando tem de se redesenhar. */
fun appSyntaxThemeId(appearance: AppearanceSettings): String = "$SYNTAX_FOLLOWS_APP:${appearance.themeId}:${appearance.accent}:${appearance.amoled}"

fun syntaxTheme(id: String): SyntaxThemePreset =
    SyntaxThemePresets.firstOrNull { it.id == id } ?: appSyntaxTheme(id) ?: SyntaxThemePresets.first()

private fun appSyntaxTheme(id: String): SyntaxThemePreset? {
    val parts = id.split(':')
    if (parts.size != 4 || parts[0] != SYNTAX_FOLLOWS_APP) return null
    val app = IdeThemePresets.firstOrNull { it.id == parts[1] } ?: return null
    val accent = parts[2].toIntOrNull() ?: return null
    val base = SyntaxThemePresets.first { it.id == (mapOf("vscode" to "dark_plus", "nord" to "one_dark", "dracula" to "dracula", "solarized" to "solarized")[app.id] ?: "amatch") }
    val background = if (parts[3] == "true") 0xFF000000.toInt() else app.background
    fun tint(alpha: Int) = (accent and 0x00FFFFFF) or (alpha shl 24)
    return base.copy(
        id = id, name = "Cor da app", background = background, gutterBackground = background, statusBackground = app.surface,
        keyword = accent, tag = accent, currentLine = tint(0x16), bracket = tint(0x55),
    )
}

fun syntaxTokenColor(theme: SyntaxThemePreset, kind: Int): Int? = when (kind) {
    0 -> theme.keyword
    1 -> theme.type
    2 -> theme.function
    3 -> theme.variable
    4 -> theme.constant
    5 -> theme.number
    6, 7 -> theme.string
    8, 9 -> theme.comment
    10, 13 -> theme.annotation
    11 -> theme.foreground
    12 -> theme.muted
    14 -> theme.tag
    15 -> theme.attribute
    16 -> theme.error
    17 -> theme.todo
    18 -> theme.docTag
    else -> null
}
