package com.amatchstudio.code.ide

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * AMATCH STUDIO CODE's compact line-icon vocabulary.
 *
 * Icons share a 24 dp canvas, a 1.7 dp stroke and rounded terminals. Paths are authored
 * for this app; no CodeAssist source files or icon assets are bundled.
 */
object IdeIcons {
    private fun outline(name: String, vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        paths.forEach { path ->
            builder.addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    private fun filled(name: String, vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        paths.forEach { path ->
            builder.addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }
        return builder.build()
    }

    val add = outline("add", "M12 5V19", "M5 12H19")
    val folderPlus = outline(
        "folder-plus",
        "M3.5 7V6.5A1.5 1.5 0 0 1 5 5H9L11 7H19A1.5 1.5 0 0 1 20.5 8.5V17.5A1.5 1.5 0 0 1 19 19H5A1.5 1.5 0 0 1 3.5 17.5Z",
        "M16.5 12.5V18.5",
        "M13.5 15.5H19.5",
    )
    val filePlus = outline(
        "file-plus",
        "M6.5 3.5H14L18.5 8V19A1.5 1.5 0 0 1 17 20.5H7A1.5 1.5 0 0 1 5.5 19V5A1.5 1.5 0 0 1 7 3.5",
        "M14 3.5V8H18.5",
        "M15 13V19",
        "M12 16H18",
    )
    val rename = outline(
        "rename",
        "M4.5 16.5V20H8L19.5 8.5L16 5Z",
        "M14.5 6.5L18 10",
        "M4.5 20L10 18.5",
    )
    val arrowBack = outline("arrow-back", "M19 12H5", "M11 6L5 12L11 18")
    val close = outline("close", "M6 6L18 18", "M18 6L6 18")
    val more = filled(
        "more",
        "M12 4.5A1.5 1.5 0 1 0 12 7.5A1.5 1.5 0 1 0 12 4.5Z",
        "M12 10.5A1.5 1.5 0 1 0 12 13.5A1.5 1.5 0 1 0 12 10.5Z",
        "M12 16.5A1.5 1.5 0 1 0 12 19.5A1.5 1.5 0 1 0 12 16.5Z",
    )
    val caretUp = outline("caret-up", "M6.5 14.5L12 9L17.5 14.5")
    val caretDown = outline("caret-down", "M6.5 9.5L12 15L17.5 9.5")
    val caretRight = outline("caret-right", "M9 5L16 12L9 19")
    val panelLeft = outline(
        "panel-left",
        "M4.5 4.5H19.5A1.5 1.5 0 0 1 21 6V18A1.5 1.5 0 0 1 19.5 19.5H4.5A1.5 1.5 0 0 1 3 18V6A1.5 1.5 0 0 1 4.5 4.5Z",
        "M9 4.5V19.5",
    )
    val packageBox = outline(
        "package-box",
        "M4.5 4.5H10V10H4.5Z",
        "M14 4.5H19.5V10H14Z",
        "M4.5 14H10V19.5H4.5Z",
        "M14 14H19.5V19.5H14Z",
    )
    val folder = outline(
        "folder",
        "M3.5 7V6.5A1.5 1.5 0 0 1 5 5H9L11 7H19A1.5 1.5 0 0 1 20.5 8.5V17.5A1.5 1.5 0 0 1 19 19H5A1.5 1.5 0 0 1 3.5 17.5Z",
    )
    val folderOpen = outline(
        "folder-open",
        "M3.5 9V7A1.5 1.5 0 0 1 5 5.5H9L11 7.5H19A1.5 1.5 0 0 1 20.5 9",
        "M3 10H21L18.5 18.5H5Z",
    )
    val file = outline(
        "file",
        "M6.5 3.5H14L18.5 8V19A1.5 1.5 0 0 1 17 20.5H7A1.5 1.5 0 0 1 5.5 19V5A1.5 1.5 0 0 1 7 3.5",
        "M14 3.5V8H18.5",
    )
    val mic = outline("mic", "M12 3.5A3 3 0 0 0 9 6.5V12A3 3 0 0 0 15 12V6.5A3 3 0 0 0 12 3.5Z", "M5.5 11.5V12A6.5 6.5 0 0 0 18.5 12V11.5", "M12 18.5V21", "M9 21H15")
    val thumbUp = outline("thumb-up", "M7 10V20H4V10Z", "M7 10L11 4A2 2 0 0 1 13 6V10H18A2 2 0 0 1 20 12L18 18A2 2 0 0 1 16 20H7")
    val thumbDown = outline("thumb-down", "M7 14V4H4V14Z", "M7 14L11 20A2 2 0 0 0 13 18V14H18A2 2 0 0 0 20 12L18 6A2 2 0 0 0 16 4H7")
    val volume = outline("volume", "M4 9V15H8L13 19V5L8 9Z", "M16 9A5 5 0 0 1 16 15", "M18.5 6.5A9 9 0 0 1 18.5 17.5")
    val search = outline(
        "search",
        "M10.5 4.5A6 6 0 1 0 10.5 16.5A6 6 0 1 0 10.5 4.5Z",
        "M15 15L20 20",
    )
    val terminal = outline(
        "terminal",
        "M4 5.5A1.5 1.5 0 0 1 5.5 4H18.5A1.5 1.5 0 0 1 20 5.5V18.5A1.5 1.5 0 0 1 18.5 20H5.5A1.5 1.5 0 0 1 4 18.5Z",
        "M7 9L10 12L7 15",
        "M12.5 15H17",
    )
    val keyboard = outline(
        "keyboard",
        "M3.5 6.5H20.5V17.5H3.5Z",
        "M6 9H8V10.5H6Z",
        "M9 9H11V10.5H9Z",
        "M12 9H14V10.5H12Z",
        "M15 9H17V10.5H15Z",
        "M18 9H19V10.5H18Z",
        "M6 12H8V13.5H6Z",
        "M9 12H11V13.5H9Z",
        "M12 12H17V13.5H12Z",
        "M18 12H19V13.5H18Z",
    )
    val play = filled("play", "M8 5.5L19 12L8 18.5Z")
    val stop = filled("stop", "M7 7H17V17H7Z")
    val copy = outline(
        "copy",
        "M8 8V4.5H19.5V16H16",
        "M4.5 8H16V19.5H4.5Z",
    )
    val save = outline(
        "save",
        "M5 4.5H16.5L19.5 7.5V19A1.5 1.5 0 0 1 18 20.5H6A1.5 1.5 0 0 1 4.5 19V5A0.5 0.5 0 0 1 5 4.5Z",
        "M8 4.5V9H15V4.5",
        "M8 20V13H16V20",
    )
    val undo = outline("undo", "M9 7L4.5 11.5L9 16", "M5 11.5H14A5.5 5.5 0 0 1 19.5 17")
    val redo = outline("redo", "M15 7L19.5 11.5L15 16", "M19 11.5H10A5.5 5.5 0 0 0 4.5 17")
    val delete = outline(
        "delete",
        "M4.5 7H19.5",
        "M9 7V4.5H15V7",
        "M6.5 7L7.5 19A1.5 1.5 0 0 0 9 20.5H15A1.5 1.5 0 0 0 16.5 19L17.5 7",
        "M10 10.5V17",
        "M14 10.5V17",
    )
    val refresh = outline(
        "refresh",
        "M19.5 9A7.5 7.5 0 0 0 6 6L4.5 8",
        "M4.5 4.5V8H8",
        "M4.5 15A7.5 7.5 0 0 0 18 18L19.5 16",
        "M19.5 19.5V16H16",
    )
    val settings = outline(
        "settings",
        "M12 3.5V5.2",
        "M12 18.8V20.5",
        "M3.5 12H5.2",
        "M18.8 12H20.5",
        "M6 6L7.2 7.2",
        "M16.8 16.8L18 18",
        "M18 6L16.8 7.2",
        "M7.2 16.8L6 18",
        "M16.8 12A4.8 4.8 0 1 0 7.2 12A4.8 4.8 0 1 0 16.8 12Z",
    )
    val code = outline("code", "M8.5 7L4 12L8.5 17", "M15.5 7L20 12L15.5 17", "M13.5 5L10.5 19")
    val palette = outline(
        "palette",
        "M12 3.5A8.5 8.5 0 1 0 12 20.5H14A2.5 2.5 0 0 0 16.5 18A2.5 2.5 0 0 0 14 15.5H13A2 2 0 0 1 13 11.5H17A3.5 3.5 0 0 0 20.5 8",
        "M7.5 10H7.51",
        "M10 7H10.01",
        "M14 7H14.01",
        "M17 10H17.01",
    )
    val lock = outline(
        "lock",
        "M6 10H18A1.5 1.5 0 0 1 19.5 11.5V19A1.5 1.5 0 0 1 18 20.5H6A1.5 1.5 0 0 1 4.5 19V11.5A1.5 1.5 0 0 1 6 10Z",
        "M8 10V7A4 4 0 0 1 16 7V10",
        "M12 14V17",
    )
    val build = outline(
        "build",
        "M14 6A5 5 0 0 0 7.5 12.5L4.5 15.5A2.12 2.12 0 0 0 7.5 18.5L10.5 15.5A5 5 0 0 0 17 9L14 12L11 9Z",
        "M15 5L19 9",
    )
    val list = outline("list", "M9 6H20", "M9 12H20", "M9 18H20", "M4 6H4.01", "M4 12H4.01", "M4 18H4.01")
    val info = outline("info", "M12 20.5A8.5 8.5 0 1 0 12 3.5A8.5 8.5 0 1 0 12 20.5Z", "M12 11V16", "M12 8H12.01")
    val image = outline(
        "image",
        "M5.5 4.5H18.5A1.5 1.5 0 0 1 20 6V18A1.5 1.5 0 0 1 18.5 19.5H5.5A1.5 1.5 0 0 1 4 18V6A1.5 1.5 0 0 1 5.5 4.5Z",
        "M4.5 15L9 10.5L13 14.5L15.5 12L20 16.5",
        "M15.5 8H15.51",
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
    // Neutral launcher fallback: an app tile, never a letter derived from the IDE name.
    val app = outline(
        "app",
        "M7 3.8H17A3.2 3.2 0 0 1 20.2 7V17A3.2 3.2 0 0 1 17 20.2H7A3.2 3.2 0 0 1 3.8 17V7A3.2 3.2 0 0 1 7 3.8Z",
        "M8 8H16V16H8Z",
    )
}
