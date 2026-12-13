package com.qtcreatormobile.app.ide

import androidx.compose.ui.unit.dp

/**
 * Shared UI scale for QT Creator Mobile.
 *
 * Values were checked against CodeAssist's actual Compose source. QT Creator Mobile
 * keeps its own tokens and visual identity; shared values are adopted only where they
 * improve touch ergonomics and visual rhythm on Android.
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
        val extraSmall = 8.dp
        val small = 10.dp
        val control = 12.dp
        val medium = 20.dp
        val large = 26.dp
        val extraLarge = 32.dp
        val sheet = 32.dp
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
        val wideHomeBreakpoint = 840.dp
        val homeSidebarWidth = 220.dp
        val homeSidebarItemHeight = 40.dp
        val toolWindowHeader = 40.dp
        val bottomDock = 54.dp
        val projectTile = 46.dp
        val fileRowMinimum = 40.dp
        val homeNavigation = 82.dp
        val buttonHeight = 40.dp
        val cardRadius = 20.dp
    }
}
