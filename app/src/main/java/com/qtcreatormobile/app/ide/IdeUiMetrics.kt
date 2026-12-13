package com.qtcreatormobile.app.ide

import androidx.compose.ui.unit.dp

/**
 * Shared UI scale for QT Creator Mobile.
 *
 * The scale is informed by public CodeAssist UI measurements, but is tuned to this app's
 * compact Android workspace and is maintained independently.
 */
object IdeUiMetrics {
    object Spacing {
        val x1 = 4.dp
        val x2 = 8.dp
        val x3 = 12.dp
        val x4 = 16.dp
        val x5 = 20.dp
        val x6 = 24.dp
        val x7 = 28.dp
        val x8 = 32.dp
        val x10 = 40.dp
        val x12 = 48.dp
    }

    object Radius {
        val extraSmall = 6.dp
        val small = 9.dp
        val control = 12.dp
        val medium = 14.dp
        val large = 18.dp
        val extraLarge = 24.dp
        val sheet = 26.dp
        val pill = 999.dp
    }

    object Icon {
        val inline = 14.dp
        val small = 16.dp
        val toolbar = 18.dp
        val standard = 20.dp
        val navigation = 24.dp
        val illustration = 28.dp
    }

    object Layout {
        val touchTarget = 44.dp
        val topBar = 52.dp
        val toolWindowHeader = 40.dp
        val bottomDock = 60.dp
        val projectTile = 40.dp
        val fileRowMinimum = 40.dp
        val homeNavigation = 64.dp
        val buttonHeight = 40.dp
        val cardRadius = 18.dp
    }
}
