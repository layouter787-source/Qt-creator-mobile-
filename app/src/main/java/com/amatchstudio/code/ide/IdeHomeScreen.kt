package com.amatchstudio.code.ide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.projectmodel.ProjectTemplate
import com.amatchstudio.code.projectmodel.ProjectTemplates
import java.text.DateFormat
import java.util.Date

private object HomePalette {
    // AMATCH STUDIO CODE keeps its own dark navy surfaces and teal accent.
    val Background = Color(0xFF161719)
    val Surface = Color(0xFF232428)
    val SurfaceRaised = Color(0xFF2B2C31)
    val Text = Color(0xFFE9E9EC)
    val Muted = Color(0xFFA0A1AA)
    val Mint = Color(0xFFCDF14A)
    val MintDark = Color(0xFF394A0C)
    val Green = Color(0xFF34D058)
    val Purple = Color(0xFF2B2C31)
}

@Composable
fun IdeHomeScreen(
    state: IdeUiState,
    onOpen: (ProjectEntry) -> Unit,
    onDelete: (ProjectEntry) -> Unit,
    onCreate: (templateId: String, name: String, packageName: String, minSdk: Int, targetSdk: Int) -> String?,
    suggestPackage: (String) -> String,
    onSettings: () -> Unit,
    onTerminal: () -> Unit,
    onRefresh: () -> Unit,
    onSetIcon: (ProjectEntry, Uri) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<ProjectTemplate?>(null) }
    var pendingDelete by remember { mutableStateOf<ProjectEntry?>(null) }
    var moreMenu by remember { mutableStateOf(false) }
    var projectQuery by remember { mutableStateOf("") }
    var sortByName by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var iconTarget by remember { mutableStateOf<ProjectEntry?>(null) }
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = iconTarget
        if (uri != null && target != null) onSetIcon(target, uri)
        iconTarget = null
    }

    BackHandler(enabled = creating) {
        if (selectedTemplate != null) selectedTemplate = null else creating = false
    }

    val visibleProjects = remember(state.projects, projectQuery, sortByName) {
        state.projects
            .filter { entry ->
                projectQuery.isBlank() ||
                    entry.name.contains(projectQuery, ignoreCase = true) ||
                    entry.dir.absolutePath.contains(projectQuery, ignoreCase = true) ||
                    entry.languages.contains(projectQuery, ignoreCase = true)
            }
            .let { entries ->
                if (sortByName) entries.sortedBy { it.name.lowercase() }
                else entries.sortedByDescending { it.modified }
            }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = HomePalette.Background) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val wideLayout = maxWidth >= IdeUiMetrics.Layout.wideHomeBreakpoint && !creating
            val wideProjectMetadata = maxWidth >= 760.dp
            Row(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                if (wideLayout) {
                    HomeWideSidebar(onProjects = onRefresh, onTerminal = onTerminal, onSettings = onSettings)
                }
                Column(modifier = Modifier.weight(1f).fillMaxSize()) {
            if (creating) {
                if (selectedTemplate == null) {
                    NewProjectTemplatePicker(
                        templates = ProjectTemplates.all,
                        onBack = { creating = false },
                        onSelect = { selectedTemplate = it },
                    )
                } else {
                    NewProjectFlow(
                        template = selectedTemplate!!,
                        suggestPackage = suggestPackage,
                        onBack = { selectedTemplate = null },
                        onCreate = onCreate,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(
                        start = IdeUiMetrics.Spacing.x4,
                        end = IdeUiMetrics.Spacing.x2,
                        top = IdeUiMetrics.Spacing.x3,
                        bottom = IdeUiMetrics.Spacing.x2,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Projects",
                        modifier = Modifier.weight(1f),
                        color = HomePalette.Text,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    HomeIconButton(IdeIcons.terminal, "Terminal", onTerminal)
                    HomeIconButton(IdeIcons.settings, "Configurações", onSettings)
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { creating = true; selectedTemplate = null },
                        modifier = Modifier.size(IdeUiMetrics.Layout.homeCreateButton),
                        shape = RoundedCornerShape(IdeUiMetrics.Radius.medium),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = HomePalette.Mint,
                            contentColor = Color(0xFF052B2B),
                        ),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(IdeIcons.add, contentDescription = "New project", modifier = Modifier.size(IdeUiMetrics.Icon.standard))

                    }
                    Box {
                        Surface(
                            modifier = Modifier.size(IdeUiMetrics.Layout.homeActionButton).clickable { moreMenu = true },
                            shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
                            color = HomePalette.Purple,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(IdeIcons.more, contentDescription = "Mais opções", tint = HomePalette.Text, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                            }
                        }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Refresh projects") },
                                leadingIcon = { Icon(IdeIcons.refresh, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) },
                                onClick = { moreMenu = false; onRefresh() },
                            )
                            DropdownMenuItem(
                                text = { Text("Terminal") },
                                leadingIcon = { Icon(IdeIcons.terminal, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) },
                                onClick = { moreMenu = false; onTerminal() },
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                leadingIcon = { Icon(IdeIcons.settings, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) },
                                onClick = { moreMenu = false; onSettings() },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = projectQuery,
                        onValueChange = { projectQuery = it },
                        modifier = Modifier.weight(1f).height(IdeUiMetrics.Layout.homeSearchField),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall,
                        placeholder = { Text("Search projects", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = { Icon(IdeIcons.search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                    Box {
                        TextButton(
                            onClick = { sortMenu = true },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                        ) {
                            Text(if (sortByName) "Name" else "Recent", color = HomePalette.Muted, style = MaterialTheme.typography.labelMedium)
                            Icon(IdeIcons.caretRight, contentDescription = null, modifier = Modifier.size(13.dp).rotate(90f), tint = HomePalette.Muted)
                        }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            DropdownMenuItem(text = { Text("Recently modified") }, onClick = { sortByName = false; sortMenu = false })
                            DropdownMenuItem(text = { Text("Name") }, onClick = { sortByName = true; sortMenu = false })
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = RoundedCornerShape(50), color = HomePalette.MintDark) {
                        Text(
                            "Projects  ${visibleProjects.size}",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            color = HomePalette.Mint,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onRefresh) { Text("Refresh", color = HomePalette.Muted) }
                }

                if (visibleProjects.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (state.projects.isEmpty()) "No projects yet" else "No matching projects", color = HomePalette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (state.projects.isEmpty()) "Create a project from one of the available C, C++, Java and Kotlin templates." else "Try another project name or path.",
                                color = HomePalette.Muted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
                    ) {
                        items(visibleProjects, key = { it.dir.absolutePath }) { entry ->
                            var menu by remember { mutableStateOf(false) }
                            if (wideLayout) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth().clickable { onOpen(entry) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = HomePalette.Surface,
                                ) {
                                    Row(
                                    modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.homeProjectRow).padding(start = 10.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.small), color = Color(0xFF0A211F)) {
                                            Box(Modifier.size(IdeUiMetrics.Layout.settingsIconTile), contentAlignment = Alignment.Center) {
                                                ProjectLauncherIcon(entry.launcherIcon)
                                            }
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(entry.name, color = HomePalette.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(entry.dir.absolutePath, color = HomePalette.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (wideProjectMetadata) {
                                            Text(entry.languages.ifBlank { "Android" }, color = HomePalette.Muted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.width(92.dp), overflow = TextOverflow.Ellipsis)
                                            Text(
                                                DateFormat.getDateInstance(DateFormat.SHORT).format(Date(entry.modified)),
                                                color = HomePalette.Muted.copy(alpha = 0.75f), fontSize = 10.sp, maxLines = 1,
                                                modifier = Modifier.width(72.dp), textAlign = TextAlign.End,
                                            )
                                        }
                                        Box {
                                            Box(Modifier.size(IdeUiMetrics.Layout.homeActionButton).clickable { menu = true }, contentAlignment = Alignment.Center) {
                                                Icon(IdeIcons.more, contentDescription = "Opções do projeto", tint = HomePalette.Muted, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar))
                                            }
                                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                                DropdownMenuItem(text = { Text("Open") }, leadingIcon = { Icon(IdeIcons.folderOpen, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; onOpen(entry) })
                                                DropdownMenuItem(text = { Text("Change app icon") }, leadingIcon = { Icon(IdeIcons.image, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; iconTarget = entry; iconPicker.launch("image/*") })
                                                DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(IdeIcons.delete, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; pendingDelete = entry })
                                            }
                                        }
                                    }
                                }
                            } else {
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable { onOpen(entry) },
                                    shape = RoundedCornerShape(IdeUiMetrics.Layout.homeProjectCardRadius),
                                    colors = CardDefaults.cardColors(containerColor = HomePalette.Surface),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF0A211F)) {
                                            Box(Modifier.size(IdeUiMetrics.Layout.projectTile), contentAlignment = Alignment.Center) {
                                                ProjectLauncherIcon(entry.launcherIcon)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(entry.name, color = HomePalette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            Text("Android  ·  ${entry.languages.ifBlank { "Project" }}", color = HomePalette.Muted, fontSize = 11.sp, maxLines = 1)
                                            Text(
                                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.modified)),
                                                color = HomePalette.Muted.copy(alpha = 0.75f), fontSize = 11.sp,
                                            )
                                        }
                                        Box {
                                            HomeIconButton(IdeIcons.more, "Opções do projeto") { menu = true }
                                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                                DropdownMenuItem(text = { Text("Open") }, leadingIcon = { Icon(IdeIcons.folderOpen, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; onOpen(entry) })
                                                DropdownMenuItem(text = { Text("Change app icon") }, leadingIcon = { Icon(IdeIcons.image, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; iconTarget = entry; iconPicker.launch("image/*") })
                                                DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(IdeIcons.delete, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; pendingDelete = entry })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!wideLayout && !creating) {
                    HomePrimaryNavigation(
                        selected = "projects",
                        onProjects = onRefresh,
                        onTerminal = onTerminal,
                        onSettings = onSettings,
                    )
    
                }
            }
        }
            }
        }
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete project?") },
            text = { Text("\"${entry.name}\" and all its files will be deleted. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { onDelete(entry); pendingDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun HomePrimaryNavigation(
    selected: String,
    onProjects: () -> Unit,
    onTerminal: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(IdeUiMetrics.Layout.homeNavigation)
            .background(HomePalette.Surface)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeNavItem("Projects", IdeIcons.folder, selected == "projects", onProjects, Modifier.weight(1f))
        HomeNavItem("Terminal", IdeIcons.terminal, selected == "terminal", onTerminal, Modifier.weight(1f))
        HomeNavItem("Settings", IdeIcons.settings, selected == "settings", onSettings, Modifier.weight(1f))
    }
}

@Composable
private fun ProjectLauncherIcon(iconFile: java.io.File?) {
    val bitmap = remember(iconFile?.absolutePath, iconFile?.lastModified()) {
        iconFile?.takeIf { it.isFile }?.let { file ->
            runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "Ícone do aplicativo",
            modifier = Modifier.size(IdeUiMetrics.Layout.projectTile),
        )
    } else {
        Icon(
            IdeIcons.app,
            contentDescription = "Ícone padrão do projeto",
            tint = HomePalette.Mint,
            modifier = Modifier.size(IdeUiMetrics.Icon.navigation),
        )
    }
}

@Composable
private fun HomeWideSidebar(
    onProjects: () -> Unit,
    onTerminal: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(IdeUiMetrics.Layout.homeSidebarWidth)
                .fillMaxHeight()
                .background(HomePalette.SurfaceRaised)
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                "AMATCH STUDIO CODE",
                color = HomePalette.Text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 16.dp),
            )
            HomeSidebarItem("Projects", IdeIcons.folder, selected = true, onClick = onProjects)
            HomeSidebarItem("Terminal", IdeIcons.terminal, selected = false, onClick = onTerminal)
            HomeSidebarItem("Settings", IdeIcons.settings, selected = false, onClick = onSettings)
        }
        Box(
            modifier = Modifier.width(1.dp).fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
    }
}

@Composable
private fun HomeSidebarItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IdeUiMetrics.Layout.homeSidebarItemHeight)
            .background(
                if (selected) HomePalette.MintDark else Color.Transparent,
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (selected) HomePalette.Mint else HomePalette.Muted,
        )
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = if (selected) HomePalette.Text else HomePalette.Muted,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(IdeUiMetrics.Layout.homeActionButton).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(18.dp), tint = HomePalette.Muted)
    }
}

@Composable
private fun HomeNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillWidth by animateDpAsState(
        targetValue = if (selected) IdeUiMetrics.Layout.workspaceNavPillSelected else IdeUiMetrics.Layout.workspaceNavPillIdle,
        label = "homeNavPill",
    )
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .width(pillWidth)
                .height(IdeUiMetrics.Layout.homeNavigationPill)
                .background(
                    color = if (selected) HomePalette.MintDark else Color.Transparent,
                    shape = RoundedCornerShape(IdeUiMetrics.Radius.pill),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(IdeUiMetrics.Layout.homeNavigationIcon),
                tint = if (selected) HomePalette.Mint else HomePalette.Muted,
            )
        }
        Text(
            label,
            color = if (selected) HomePalette.Text else HomePalette.Muted,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun NewProjectTemplatePicker(
    templates: List<ProjectTemplate>,
    onBack: () -> Unit,
    onSelect: (ProjectTemplate) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    val categories = listOf("All", "C/C++", "Android mixed", "Java", "Kotlin")
    fun matchesCategory(template: ProjectTemplate, selected: String): Boolean = when (selected) {
        "All" -> true
        "C/C++" -> template.languages.any { it.equals("C", true) || it.equals("C++", true) }
        "Android mixed" -> template.languages.size > 1
        else -> template.languages.any { it.equals(selected, ignoreCase = true) }
    }
    val filtered = templates.filter { template ->
        val matchesQuery = query.isBlank() ||
            template.title.contains(query, ignoreCase = true) ||
            template.description.contains(query, ignoreCase = true)
        matchesQuery && matchesCategory(template, category)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeIconButton(IdeIcons.arrowBack, "Voltar", onBack)
            Column(Modifier.weight(1f)) {
                Text("New Project", color = HomePalette.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                Text("Choose a starting point.", color = HomePalette.Muted, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.homeSearchField),
            placeholder = { Text("Search templates") },
            leadingIcon = { Icon(IdeIcons.search, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.standard)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { item ->
                val count = templates.count { matchesCategory(it, item) }
                FilterChip(
                    selected = category == item,
                    onClick = { category = item },
                    label = { Text("$item  $count") },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = HomePalette.SurfaceRaised,
                        labelColor = HomePalette.Muted,
                        selectedContainerColor = HomePalette.MintDark,
                        selectedLabelColor = HomePalette.Mint,
                    ),
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.id }) { template ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onSelect(template) },
                    shape = RoundedCornerShape(IdeUiMetrics.Layout.homeTemplateCardRadius),
                    colors = CardDefaults.cardColors(containerColor = HomePalette.Surface),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = RoundedCornerShape(14.dp), color = HomePalette.SurfaceRaised) {
                            Box(Modifier.size(IdeUiMetrics.Layout.homeTemplateIconTile), contentAlignment = Alignment.Center) {
                                Icon(IdeIcons.code, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.navigation), tint = HomePalette.Green)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(template.title, color = HomePalette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(template.description, color = HomePalette.Muted, fontSize = 12.sp)
                            Text(
                                (template.languages + if (template.languages.any { it.equals("C++", true) || it.equals("C", true) }) listOf("CMake") else emptyList()).joinToString(" · "),
                                color = HomePalette.Green,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun androidReleaseLabel(api: Int): String = when (api) {
    26 -> "Android 8.0"
    27 -> "Android 8.1"
    28 -> "Android 9"
    29 -> "Android 10"
    30 -> "Android 11"
    31 -> "Android 12"
    32 -> "Android 12L"
    33 -> "Android 13"
    34 -> "Android 14"
    else -> "Android API $api"
}

@Composable
private fun NewProjectFlow(
    template: ProjectTemplate,
    suggestPackage: (String) -> String,
    onBack: () -> Unit,
    onCreate: (String, String, String, Int, Int) -> String?,
) {
    var name by remember(template.id) { mutableStateOf("MyApp") }
    var packageName by remember(template.id) { mutableStateOf("com.amatch.myapp") }
    var packageEdited by remember(template.id) { mutableStateOf(false) }
    var minSdk by remember(template.id) { mutableStateOf(ProjectTemplates.supportedMinSdkLevels.first()) }
    var targetSdk by remember(template.id) { mutableStateOf(ProjectTemplates.supportedTargetSdkLevels.last()) }
    var sdkMenuExpanded by remember(template.id) { mutableStateOf(false) }
    var targetSdkMenuExpanded by remember(template.id) { mutableStateOf(false) }
    var error by remember(template.id) { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeIconButton(IdeIcons.arrowBack, "Voltar", onBack)
            Column(Modifier.weight(1f)) {
                Text(template.title, color = HomePalette.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                Text(template.description, color = HomePalette.Muted, fontSize = 13.sp)
            }
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    if (!packageEdited) packageName = suggestPackage(it)
                    error = null
                },
                label = { Text("Project name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            )
            OutlinedTextField(
                value = packageName,
                onValueChange = { packageName = it; packageEdited = true; error = null },
                label = { Text("Package name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Languages", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                template.languages.forEach { language ->
                    Surface(shape = RoundedCornerShape(50), color = HomePalette.MintDark) {
                        Text(language, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = HomePalette.Mint)
                    }
                }
            }

            Text("Minimum SDK", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Box {
                Surface(
                    modifier = Modifier.clickable { sdkMenuExpanded = true },
                    shape = RoundedCornerShape(50),
                    color = HomePalette.MintDark,
                ) {
                    Text(
                        "API $minSdk · ${androidReleaseLabel(minSdk)}  ▾",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        color = HomePalette.Mint,
                    )
                }
                DropdownMenu(expanded = sdkMenuExpanded, onDismissRequest = { sdkMenuExpanded = false }) {
                    ProjectTemplates.supportedMinSdkLevels.forEach { api ->
                        DropdownMenuItem(
                            text = { Text("API $api · ${androidReleaseLabel(api)}") },
                            onClick = {
                                minSdk = api
                                if (targetSdk < api) targetSdk = api
                                sdkMenuExpanded = false
                                error = null
                            },
                        )
                    }
                }
            }
            Text(
                "Oldest Android API allowed to install this app.",
                color = HomePalette.Muted,
                fontSize = 12.sp,
            )

            Text("Target SDK", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Box {
                Surface(
                    modifier = Modifier.clickable { targetSdkMenuExpanded = true },
                    shape = RoundedCornerShape(50),
                    color = HomePalette.MintDark,
                ) {
                    Text(
                        "API $targetSdk · ${androidReleaseLabel(targetSdk)}  ▾",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        color = HomePalette.Mint,
                    )
                }
                DropdownMenu(
                    expanded = targetSdkMenuExpanded,
                    onDismissRequest = { targetSdkMenuExpanded = false },
                ) {
                    ProjectTemplates.supportedTargetSdkLevels.filter { it >= minSdk }.forEach { api ->
                        DropdownMenuItem(
                            text = { Text("API $api · ${androidReleaseLabel(api)}") },
                            onClick = {
                                targetSdk = api
                                targetSdkMenuExpanded = false
                                error = null
                            },
                        )
                    }
                }
            }
            Text(
                "Android behavior compatibility level. The current build engine only contains Android platform API ${com.amatchstudio.code.projectmodel.AndroidSdkLevels.COMPILE_SDK}.",
                color = HomePalette.Muted,
                fontSize = 12.sp,
            )

            Text("Compile SDK", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Surface(
                shape = RoundedCornerShape(50),
                color = HomePalette.SurfaceRaised,
            ) {
                Text(
                    "API ${com.amatchstudio.code.projectmodel.AndroidSdkLevels.COMPILE_SDK} · fixed by installed android.jar",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    color = HomePalette.Text,
                )
            }
            if (template.languages.any { it.equals("C++", true) || it.equals("C", true) }) {
                Text("Native project files include CMakeLists.txt, src/native/ and src/native/include/.", color = HomePalette.Muted, fontSize = 12.sp)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        }
        Button(
            onClick = {
                val result = onCreate(template.id, name.trim(), packageName.trim(), minSdk, targetSdk)
                if (result != null) error = result
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(44.dp),
            shape = RoundedCornerShape(16.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = HomePalette.Mint,
                contentColor = Color(0xFF052B2B),
            ),
        ) {
            Text("Create project", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
