package com.qtcreatormobile.app.ide

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * QT Creator Mobile's compact line-icon vocabulary.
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
    val arrowBack = outline("arrow-back", "M19 12H5", "M11 6L5 12L11 18")
    val close = outline("close", "M6 6L18 18", "M18 6L6 18")
    val more = filled(
        "more",
        "M12 4.5A1.5 1.5 0 1 0 12 7.5A1.5 1.5 0 1 0 12 4.5Z",
        "M12 10.5A1.5 1.5 0 1 0 12 13.5A1.5 1.5 0 1 0 12 10.5Z",
        "M12 16.5A1.5 1.5 0 1 0 12 19.5A1.5 1.5 0 1 0 12 16.5Z",
    )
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
    // Neutral launcher fallback: an app tile, never a letter derived from the IDE name.
    val app = outline(
        "app",
        "M7 3.8H17A3.2 3.2 0 0 1 20.2 7V17A3.2 3.2 0 0 1 17 20.2H7A3.2 3.2 0 0 1 3.8 17V7A3.2 3.2 0 0 1 7 3.8Z",
        "M8 8H16V16H8Z",
    )
}
