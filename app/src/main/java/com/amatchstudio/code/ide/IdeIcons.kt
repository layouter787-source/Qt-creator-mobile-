package com.amatchstudio.code.ide

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The icon set: Lucide shapes (ISC licence, see docs/THIRD_PARTY_NOTICES.md) on a 24 dp canvas,
 * with a 1.7 dp stroke and rounded ends. Each icon is parsed the first time it is drawn.
 */
object IdeIcons {
    /** Setas que apontam para o início ou o fim da leitura e trocam de lado nas línguas da direita para a esquerda. */
    private val DIRECTIONAL = setOf("arrow-left", "chevron-right", "chevron-left", "panel-left")

    private fun icon(name: String, filled: Boolean, vararg paths: String) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = name in DIRECTIONAL).apply {
            paths.forEach { path ->
                addPath(
                    pathData = PathParser().parsePathString(path).toNodes(),
                    fill = if (filled) SolidColor(Color.Black) else null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 1.7f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
    }

    val eye: ImageVector by icon(
        "eye", false,
        "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0",
        "M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
    )
    val phone: ImageVector by icon(
        "smartphone", false,
        "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z",
        "M12 18h.01",
    )
    val rotate: ImageVector by icon(
        "rotate-ccw-square", false,
        "M20 9V7a2 2 0 0 0-2-2h-6",
        "m15 2-3 3 3 3",
        "M20 13v5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2h2",
    )
    val moon: ImageVector by icon(
        "moon", false,
        "M20.985 12.486a9 9 0 1 1-9.473-9.472c.405-.022.617.46.402.803a6 6 0 0 0 8.268 8.268c.344-.215.825-.004.803.401",
    )
    val sun: ImageVector by icon(
        "sun", false,
        "M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0z",
        "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41", "m17.66 17.66 1.41 1.41",
        "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41",
    )
    val add: ImageVector by icon(
        "plus", false,
        "M5 12h14",
        "M12 5v14",
    )
    val folderPlus: ImageVector by icon(
        "folder-plus", false,
        "M12 10v6",
        "M9 13h6",
        "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z",
    )
    val filePlus: ImageVector by icon(
        "file-plus", false,
        "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z",
        "M14 2v5a1 1 0 0 0 1 1h5",
        "M9 15h6",
        "M12 18v-6",
    )
    val rename: ImageVector by icon(
        "pencil", false,
        "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z",
        "m15 5 4 4",
    )
    val arrowBack: ImageVector by icon(
        "arrow-left", false,
        "m12 19-7-7 7-7",
        "M19 12H5",
    )
    val arrowUp: ImageVector by icon(
        "arrow-up", false,
        "m5 12 7-7 7 7",
        "M12 19V5",
    )
    val close: ImageVector by icon(
        "x", false,
        "M18 6 6 18",
        "m6 6 12 12",
    )
    val check: ImageVector by icon(
        "check", false,
        "M20 6 9 17l-5-5",
    )
    val more: ImageVector by icon(
        "ellipsis-vertical", false,
        "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z",
        "M11 5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z",
        "M11 19a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z",
    )
    val moreHorizontal: ImageVector by icon(
        "ellipsis", false,
        "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z",
        "M18 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z",
        "M4 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0Z",
    )
    val caretUp: ImageVector by icon(
        "chevron-up", false,
        "m18 15-6-6-6 6",
    )
    val caretDown: ImageVector by icon(
        "chevron-down", false,
        "m6 9 6 6 6-6",
    )
    val caretRight: ImageVector by icon(
        "chevron-right", false,
        "m9 18 6-6-6-6",
    )
    val caretLeft: ImageVector by icon(
        "chevron-left", false,
        "m15 18-6-6 6-6",
    )
    val panelLeft: ImageVector by icon(
        "panel-left", false,
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2Z",
        "M9 3v18",
    )
    val packageBox: ImageVector by icon(
        "package", false,
        "M11 21.73a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73z",
        "M12 22V12",
        "M3.29 7L12 12L20.71 7",
        "m7.5 4.27 9 5.15",
    )
    val folder: ImageVector by icon(
        "folder", false,
        "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z",
    )
    val folderOpen: ImageVector by icon(
        "folder-open", false,
        "m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2",
    )
    val file: ImageVector by icon(
        "file", false,
        "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z",
        "M14 2v5a1 1 0 0 0 1 1h5",
    )
    val fileText: ImageVector by icon(
        "file-text", false,
        "M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z",
        "M14 2v5a1 1 0 0 0 1 1h5",
        "M10 9H8",
        "M16 13H8",
        "M16 17H8",
    )
    val mic: ImageVector by icon(
        "mic", false,
        "M12 19v3",
        "M19 10v2a7 7 0 0 1-14 0v-2",
        "M12 2h0a3 3 0 0 1 3 3v7a3 3 0 0 1 -3 3h0a3 3 0 0 1 -3 -3v-7a3 3 0 0 1 3 -3Z",
    )
    val thumbUp: ImageVector by icon(
        "thumbs-up", false,
        "M15 5.88 14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88",
        "M7 10v12",
    )
    val thumbDown: ImageVector by icon(
        "thumbs-down", false,
        "M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88",
        "M17 14V2",
    )
    val volume: ImageVector by icon(
        "volume-2", false,
        "M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1 .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z",
        "M16 9a5 5 0 0 1 0 6",
        "M19.364 18.364a9 9 0 0 0 0-12.728",
    )
    val search: ImageVector by icon(
        "search", false,
        "m21 21-4.34-4.34",
        "M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0Z",
    )
    val terminal: ImageVector by icon(
        "square-terminal", false,
        "m7 11 2-2-2-2",
        "M11 13h4",
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2Z",
    )
    val keyboard: ImageVector by icon(
        "keyboard", false,
        "M10 8h.01",
        "M12 12h.01",
        "M14 8h.01",
        "M16 12h.01",
        "M18 8h.01",
        "M6 8h.01",
        "M7 16h10",
        "M8 12h.01",
        "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-12a2 2 0 0 1 2 -2Z",
    )
    val play: ImageVector by icon(
        "play", true,
        "M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z",
    )
    val stop: ImageVector by icon(
        "square", true,
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2Z",
    )
    val cut: ImageVector by icon(
        "scissors", false,
        "M9 6a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
        "M8.12 8.12 12 12",
        "M20 4 8.12 15.88",
        "M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
        "M14.8 14.8 20 20",
    )
    val paste: ImageVector by icon(
        "clipboard-paste", false,
        "M12 14h8",
        "M16 4h2a2 2 0 0 1 2 2v2.37",
        "m17 17 3-3-3-3",
        "M8 4H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-.37",
        "M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1h-6a1 1 0 0 1-1-1v-2a1 1 0 0 1 1-1z",
    )
    val selectAll: ImageVector by icon(
        "text-select", false,
        "M14 21h1",
        "M14 3h1",
        "M19 3a2 2 0 0 1 2 2",
        "M21 14v1",
        "M21 19a2 2 0 0 1-2 2",
        "M21 9v1",
        "M3 14v1",
        "M3 9v1",
        "M5 21a2 2 0 0 1-2-2",
        "M5 3a2 2 0 0 0-2 2",
        "M7 12h10",
        "M7 16h6",
        "M7 8h8",
        "M9 21h1",
        "M9 3h1",
    )
    val expand: ImageVector by icon(
        "unfold-horizontal", false,
        "M12 10V8",
        "M12 16v-2",
        "M12 22v-2",
        "M12 4V2",
        "m19 15 3-3-3-3",
        "M22 12h-6",
        "m5 15-3-3 3-3",
        "M8 12H2",
    )
    val comment: ImageVector by icon(
        "message-square-code", false,
        "M22 17a2 2 0 0 1-2 2H6.828a2 2 0 0 0-1.414.586l-2.202 2.202A.71.71 0 0 1 2 21.286V5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2z",
        "m10 8-3 3 3 3",
        "m14 14 3-3-3-3",
    )
    val indent: ImageVector by icon(
        "indent-increase", false,
        "M21 5H11",
        "M21 12H11",
        "M21 19H11",
        "m3 8 4 4-4 4",
    )
    val outdent: ImageVector by icon(
        "indent-decrease", false,
        "M21 5H11",
        "M21 12H11",
        "M21 19H11",
        "m7 8-4 4 4 4",
    )
    val duplicate: ImageVector by icon(
        "copy-plus", false,
        "M15 12L15 18",
        "M12 15L18 15",
        "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-10a2 2 0 0 1-2-2v-10a2 2 0 0 1 2-2z",
        "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2",
    )
    val upper: ImageVector by icon(
        "case-upper", false,
        "M15 11h4.5a1 1 0 0 1 0 5h-4a.5.5 0 0 1-.5-.5v-9a.5.5 0 0 1 .5-.5h3a1 1 0 0 1 0 5",
        "m2 16 4.039-9.69a.5.5 0 0 1 .923 0L11 16",
        "M3.304 13h6.392",
    )
    val lower: ImageVector by icon(
        "case-lower", false,
        "M10 9v7",
        "M14 6v10",
        "M21 12.5a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0z",
        "M10 12.5a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0z",
    )
    val sort: ImageVector by icon(
        "arrow-down-a-z", false,
        "m3 16 4 4 4-4",
        "M7 20V4",
        "M20 8h-5",
        "M15 10V6.5a2.5 2.5 0 0 1 5 0V10",
        "M15 14h5l-5 6h5",
    )
    val history: ImageVector by icon(
        "clipboard-list", false,
        "M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1h-6a1 1 0 0 1-1-1v-2a1 1 0 0 1 1-1z",
        "M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2",
        "M12 11h4",
        "M12 16h4",
        "M8 11h.01",
        "M8 16h.01",
    )
    val link: ImageVector by icon(
        "link", false,
        "m11 6 1.5-1.5a5 5 0 0 1 8.415 3.51A5 5 0 0 1 19.5 11.5L18 13",
        "m13 18-1.5 1.5a5 5 0 0 1-8.415-3.51A5 5 0 0 1 4.5 12.5L6 11",
        "m9 15 6-6",
    )
    val arrowDown: ImageVector by icon(
        "arrow-down", false,
        "M12 5v14",
        "m19 12-7 7-7-7",
    )
    val command: ImageVector by icon(
        "square-chevron-right", false,
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-14a2 2 0 0 1-2-2v-14a2 2 0 0 1 2-2z",
        "m10 8 4 4-4 4",
    )
    val oneLine: ImageVector by icon(
        "wrap-text", false,
        "m16 16-3 3 3 3",
        "M3 12h14.5a1 1 0 0 1 0 7H13",
        "M3 19h6",
        "M3 5h18",
    )
    val copy: ImageVector by icon(
        "copy", false,
        "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2Z",
        "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2",
    )
    val save: ImageVector by icon(
        "save", false,
        "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
        "M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7",
        "M7 3v4a1 1 0 0 0 1 1h7",
    )
    val undo: ImageVector by icon(
        "undo-2", false,
        "M9 14 4 9l5-5",
        "M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5 5.5 5.5 0 0 1-5.5 5.5H11",
    )
    val redo: ImageVector by icon(
        "redo-2", false,
        "m15 14 5-5-5-5",
        "M20 9H9.5A5.5 5.5 0 0 0 4 14.5 5.5 5.5 0 0 0 9.5 20H13",
    )
    val delete: ImageVector by icon(
        "trash-2", false,
        "M10 11v6",
        "M14 11v6",
        "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6",
        "M3 6h18",
        "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2",
    )
    val refresh: ImageVector by icon(
        "refresh-cw", false,
        "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8",
        "M21 3v5h-5",
        "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16",
        "M8 16H3v5",
    )
    val settings: ImageVector by icon(
        "settings", false,
        "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915",
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
    )
    val code: ImageVector by icon(
        "code-xml", false,
        "m18 16 4-4-4-4",
        "m6 8-4 4 4 4",
        "m14.5 4-5 16",
    )
    val braces: ImageVector by icon(
        "braces", false,
        "M8 3H7a2 2 0 0 0-2 2v5a2 2 0 0 1-2 2 2 2 0 0 1 2 2v5c0 1.1.9 2 2 2h1",
        "M16 21h1a2 2 0 0 0 2-2v-5c0-1.1.9-2 2-2a2 2 0 0 1-2-2V5a2 2 0 0 0-2-2h-1",
    )
    val palette: ImageVector by icon(
        "palette", false,
        "M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z",
        "M13 6.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0Z",
        "M17 10.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0Z",
        "M6 12.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0Z",
        "M8 7.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0Z",
    )
    val lock: ImageVector by icon(
        "lock", false,
        "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-7a2 2 0 0 1 2 -2Z",
        "M7 11V7a5 5 0 0 1 10 0v4",
    )
    val build: ImageVector by icon(
        "hammer", false,
        "m15 12-9.373 9.373a1 1 0 0 1-3.001-3L12 9",
        "m18 15 4-4",
        "m21.5 11.5-1.914-1.914A2 2 0 0 1 19 8.172v-.344a2 2 0 0 0-.586-1.414l-1.657-1.657A6 6 0 0 0 12.516 3H9l1.243 1.243A6 6 0 0 1 12 8.485V10l2 2h1.172a2 2 0 0 1 1.414.586L18.5 14.5",
    )
    val list: ImageVector by icon(
        "list", false,
        "M3 5h.01",
        "M3 12h.01",
        "M3 19h.01",
        "M8 5h13",
        "M8 12h13",
        "M8 19h13",
    )
    val info: ImageVector by icon(
        "info", false,
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z",
        "M12 16v-4",
        "M12 8h.01",
    )
    val image: ImageVector by icon(
        "image", false,
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2Z",
        "M7 9a2 2 0 1 0 4 0a2 2 0 1 0 -4 0Z",
        "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21",
    )
    val app: ImageVector by icon(
        "app-window", false,
        "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-12a2 2 0 0 1 2 -2Z",
        "M14 4v4",
        "M18 4v4",
        "M2 8h20",
    )
    val globe: ImageVector by icon(
        "globe", false,
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z",
        "M12 2a14.5 14.5 0 0 0 0 20a14.5 14.5 0 0 0 0-20",
        "M2 12h20",
    )
    val languages: ImageVector by icon(
        "languages", false,
        "m5 8 6 6",
        "m4 14 6-6 2-3",
        "M2 5h12",
        "M7 2h1",
        "m22 22-5-10-5 10",
        "M14 18h6",
    )
    val gitBranch: ImageVector by icon(
        "git-branch", false,
        "M15 6a9 9 0 0 0-9 9V3",
        "M15 6a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
    )
    val layers: ImageVector by icon(
        "layers", false,
        "M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z",
        "M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12",
        "M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17",
    )
    val share: ImageVector by icon(
        "share-2", false,
        "M15 5a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M3 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M15 19a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z",
        "M8.59 13.51L15.42 17.49",
        "M15.41 6.51L8.59 10.49",
    )
    val download: ImageVector by icon(
        "download", false,
        "M12 15V3",
        "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
        "m7 10 5 5 5-5",
    )
    val warning: ImageVector by icon(
        "triangle-alert", false,
        "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3",
        "M12 9v4",
        "M12 17h.01",
    )
    val error: ImageVector by icon(
        "circle-x", false,
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z",
        "m15 9-6 6",
        "m9 9 6 6",
    )
    val sparkle: ImageVector by icon(
        "sparkles", false,
        "M11.017 2.814a1 1 0 0 1 1.966 0l1.051 5.558a2 2 0 0 0 1.594 1.594l5.558 1.051a1 1 0 0 1 0 1.966l-5.558 1.051a2 2 0 0 0-1.594 1.594l-1.051 5.558a1 1 0 0 1-1.966 0l-1.051-5.558a2 2 0 0 0-1.594-1.594l-5.558-1.051a1 1 0 0 1 0-1.966l5.558-1.051a2 2 0 0 0 1.594-1.594z",
        "M20 2v4",
        "M22 4h-4",
        "M2 20a2 2 0 1 0 4 0a2 2 0 1 0 -4 0Z",
    )
    val attach: ImageVector by icon(
        "paperclip", false,
        "m16 6-8.414 8.586a2 2 0 0 0 2.829 2.829l8.414-8.586a4 4 0 1 0-5.657-5.657l-8.379 8.551a6 6 0 1 0 8.485 8.485l8.379-8.551",
    )
    val key: ImageVector by icon(
        "key-round", false,
        "M2.586 17.414A2 2 0 0 0 2 18.828V21a1 1 0 0 0 1 1h3a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h1a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h.172a2 2 0 0 0 1.414-.586l.814-.814a6.5 6.5 0 1 0-4-4z",
        "M16 7.5a0.5 0.5 0 1 0 1 0a0.5 0.5 0 1 0 -1 0Z",
    )
    val move: ImageVector by icon(
        "folder-input", false,
        "M2 13h8",
        "M2 9V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H20a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-1",
        "m7 16 3-3-3-3",
    )
    val box: ImageVector by icon(
        "box", false,
        "M21 8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16Z",
        "m3.3 7 8.7 5 8.7-5",
        "M12 22V12",
    )

    // The assistant mascot is the user-supplied SVG, kept as a scalable filled vector.
    val aiAssistant: ImageVector by lazy {
        ImageVector.Builder(
            name = "ai-assistant",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 1024f,
            viewportHeight = 1024f,
        ).apply {
            addPath(
                pathData = PathParser().parsePathString(
                    "M512.6144 54.3232a64 64 0 0 1 30.464 120.32l-0.0512 31.0784c104.7552 4.5568 200.704 25.6 255.0784 54.8864 73.6256 39.5776 110.8992 115.5072 122.5728 241.8688l4.1984-0.1536c35.328 0 64 28.672 64 64v64c0 35.328-28.672 64-64 64l-4.9664-0.2048c-12.1344 106.2912-46.592 184.4224-99.9936 216.3712-80.2304 43.8272-156.5696 61.952-311.1936 62.3104-154.5728-0.3072-230.7072-18.5856-312.8832-63.488-51.968-31.0784-86.016-109.1584-98.0992-215.2448l-4.864 0.256c-35.328 0-64-28.672-64-64v-64c0-35.328 28.672-64 64-64l4.096 0.1536c11.776-126.3616 48.9984-202.3424 122.6752-241.92 54.9888-29.4912 152.6272-50.7904 259.328-54.9888v-32.768a64 64 0 0 1 33.6384-118.4768zM380.928 474.8288c-21.248 0-38.4 14.336-38.4 32v128c0 17.664 17.152 32 38.4 32 21.1968 0 38.4-14.336 38.4-32v-128c0-17.664-17.2032-32-38.4-32z m256 0c-21.248 0-38.4 14.336-38.4 32v128c0 17.664 17.152 32 38.4 32 21.1968 0 38.4-14.336 38.4-32v-128c0-17.664-17.2032-32-38.4-32z",
                ).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }.build()
    }
}
