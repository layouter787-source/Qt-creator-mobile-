package com.amatchstudio.code.ide

import androidx.compose.ui.unit.dp

/**
 * Shared UI scale for AMATCH STUDIO CODE.
 *
 * Sizes and spacing follow the measurements of the Code Assist app. The code, colours and
 * identity are our own.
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
        val card = 18.dp
        val large = 24.dp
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

    object Dialog {
        val formTop = 110.dp
        val formMaxWidth = 520.dp
        val alertMaxWidth = 400.dp
        val padding = 20.dp
    }

    object Chat {
        val bubbleMaxWidth = 320.dp
        val messageGap = 12.dp
        val sidePadding = 14.dp
        val composerRadius = 24.dp
        val sendButton = 48.dp
    }

    object Layout {
        val fieldHeight = 40.dp
        val homeMaxWidth = 720.dp
        val homeSide = 20.dp
        val homePrimaryAction = 64.dp
        val breadcrumb = 32.dp
        val touchTarget = 44.dp
        val topBar = 52.dp
        val workspaceToolbarButton = 34.dp
        val compactActionButton = 32.dp
        val workspaceDrawerMaxWidth = 320.dp
        val workspaceEditorReveal = 56.dp
        val editorTabStrip = 40.dp
        val editorTab = 32.dp
        val workspaceNavPillSelected = 76.dp
        val workspaceNavPillIdle = 52.dp
        val workspaceNavPillHeight = 34.dp
        val treeToolbar = 40.dp
        val treeDisclosureSlot = 18.dp
        val treeIndent = 16.dp
        val wideHomeBreakpoint = 600.dp
        val homeSidebarWidth = 220.dp
        val homeSidebarItemHeight = 40.dp
        val homeActionButton = 44.dp
        val homeCreateButton = 44.dp
        val homeSearchField = 44.dp
        val homeProjectRow = 56.dp
        val homeTemplateIconTile = 44.dp
        val homeNavigationPill = 32.dp
        val homeNavigationIcon = 22.dp
        val homeProjectCardRadius = 26.dp
        val homeTemplateCardRadius = 18.dp
        val settingsBackButton = 44.dp
        val settingsIconTile = 40.dp
        val toolWindowHeader = 40.dp
        val bottomDock = 60.dp
        val projectTile = 46.dp
        val fileRowMinimum = 40.dp
        val homeNavigation = 72.dp
        val buttonHeight = 40.dp
        val cardRadius = 26.dp
    }
}
