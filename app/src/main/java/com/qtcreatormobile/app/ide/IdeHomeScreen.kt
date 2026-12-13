package com.qtcreatormobile.app.ide

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qtcreatormobile.projectmodel.ProjectTemplate
import com.qtcreatormobile.projectmodel.ProjectTemplates
import java.text.DateFormat
import java.util.Date

private object HomePalette {
    // QT Creator Mobile keeps its own dark navy surfaces and teal accent.
    val Background = Color(0xFF0E1424)
    val Surface = Color(0xFF151B2C)
    val SurfaceRaised = Color(0xFF232A3C)
    val Text = Color(0xFFDFE3F0)
    val Muted = Color(0xFFBFC6DA)
    val Mint = Color(0xFF6FE0C8)
    val MintDark = Color(0xFF005045)
    val Green = Color(0xFF34D058)
    val Purple = Color(0xFF413284)
}

@Composable
fun IdeHomeScreen(
    state: IdeUiState,
    onOpen: (ProjectEntry) -> Unit,
    onDelete: (ProjectEntry) -> Unit,
    onCreate: (templateId: String, name: String, packageName: String, minSdk: Int, targetSdk: Int) -> String?,
    suggestPackage: (String) -> String,
    onSettings: () -> Unit,
    onLogs: () -> Unit,
    onRefresh: () -> Unit,
    onSetIcon: (ProjectEntry, Uri) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<ProjectTemplate?>(null) }
    var pendingDelete by remember { mutableStateOf<ProjectEntry?>(null) }
    var moreMenu by remember { mutableStateOf(false) }
    var iconTarget by remember { mutableStateOf<ProjectEntry?>(null) }
    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = iconTarget
        if (uri != null && target != null) onSetIcon(target, uri)
        iconTarget = null
    }

    BackHandler(enabled = creating) {
        if (selectedTemplate != null) selectedTemplate = null else creating = false
    }

    Surface(modifier = Modifier.fillMaxSize(), color = HomePalette.Background) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val wideLayout = maxWidth >= IdeUiMetrics.Layout.wideHomeBreakpoint && !creating
            Row(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                if (wideLayout) {
                    HomeWideSidebar(onProjects = onRefresh, onLogs = onLogs, onSettings = onSettings)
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
                    modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 18.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Your projects",
                        modifier = Modifier.weight(1f),
                        color = HomePalette.Text,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(onClick = onLogs, modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget)) { Icon(IdeIcons.terminal, contentDescription = "Build logs", tint = HomePalette.Muted, modifier = Modifier.size(IdeUiMetrics.Icon.navigation)) }
                    IconButton(onClick = onSettings) {
                        Icon(IdeIcons.settings, contentDescription = "Configurações", tint = HomePalette.Muted, modifier = Modifier.size(IdeUiMetrics.Icon.standard))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { creating = true; selectedTemplate = null },
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(IdeUiMetrics.Radius.medium),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = HomePalette.Mint,
                            contentColor = Color(0xFF052B2B),
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                    ) {
                        Icon(IdeIcons.add, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.navigation))
                        Spacer(Modifier.width(12.dp))
                        Text("New project", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box {
                        Surface(
                            modifier = Modifier.size(IdeUiMetrics.Layout.touchTarget).clickable { moreMenu = true },
                            shape = RoundedCornerShape(18.dp),
                            color = HomePalette.Purple,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(IdeIcons.more, contentDescription = "Mais opções", tint = HomePalette.Text, modifier = Modifier.size(IdeUiMetrics.Icon.navigation))
                            }
                        }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(text = { Text("Refresh projects") }, onClick = { moreMenu = false; onRefresh() })
                            DropdownMenuItem(text = { Text("Build and system logs") }, onClick = { moreMenu = false; onLogs() })
                            DropdownMenuItem(text = { Text("Settings") }, onClick = { moreMenu = false; onSettings() })
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = RoundedCornerShape(50), color = HomePalette.MintDark) {
                        Text(
                            "Projects  ${state.projects.size}",
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                            color = HomePalette.Mint,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onRefresh) { Text("Refresh", color = HomePalette.Muted) }
                }

                if (state.projects.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No projects yet", color = HomePalette.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Create a project from one of the available C, C++, Java and Kotlin templates.",
                                color = HomePalette.Muted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 16.dp),
                    ) {
                        items(state.projects, key = { it.dir.absolutePath }) { entry ->
                            var menu by remember { mutableStateOf(false) }
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable { onOpen(entry) },
                                shape = RoundedCornerShape(IdeUiMetrics.Layout.cardRadius),
                                colors = CardDefaults.cardColors(containerColor = HomePalette.Surface),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF0A211F)) {
                                        Box(Modifier.size(IdeUiMetrics.Layout.projectTile), contentAlignment = Alignment.Center) {
                                            ProjectLauncherIcon(entry.launcherIcon)
                                        }
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.name, color = HomePalette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(
                                            "Android  ·  ${entry.languages.ifBlank { "Project" }}",
                                            color = HomePalette.Muted,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                        )
                                        Text(
                                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.modified)),
                                            color = HomePalette.Muted.copy(alpha = 0.75f),
                                            fontSize = 11.sp,
                                        )
                                    }
                                    Box {
                                        IconButton(onClick = { menu = true }) {
                                            Icon(IdeIcons.more, contentDescription = "Opções do projeto", tint = HomePalette.Muted, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar))
                                        }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; onOpen(entry) })
                                            DropdownMenuItem(
                                                text = { Text("Change app icon") },
                                                onClick = {
                                                    menu = false
                                                    iconTarget = entry
                                                    iconPicker.launch("image/*")
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete") },
                                                leadingIcon = { Icon(IdeIcons.delete, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) },
                                                onClick = { menu = false; pendingDelete = entry },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!wideLayout && !creating) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.homeNavigation).background(HomePalette.Surface).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HomeNavItem("Projects", IdeIcons.folder, true, onRefresh, Modifier.weight(1f))
                        HomeNavItem("Build logs", IdeIcons.terminal, false, onLogs, Modifier.weight(1f))
                        HomeNavItem("Settings", IdeIcons.settings, false, onSettings, Modifier.weight(1f))
                    }
    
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
    onLogs: () -> Unit,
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
                "QT Creator Mobile",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = HomePalette.Text,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 16.dp),
            )
            HomeSidebarItem("Projects", IdeIcons.folder, selected = true, onClick = onProjects)
            HomeSidebarItem("Build logs", IdeIcons.terminal, selected = false, onClick = onLogs)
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
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) HomePalette.Mint else HomePalette.Muted,
            maxLines = 1,
        )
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .width(if (selected) 76.dp else 52.dp)
                .height(34.dp)
                .background(
                    color = if (selected) HomePalette.MintDark else Color.Transparent,
                    shape = RoundedCornerShape(IdeUiMetrics.Radius.pill),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = label,
                modifier = Modifier.size(IdeUiMetrics.Icon.navigation),
                tint = if (selected) HomePalette.Mint else HomePalette.Muted,
            )
        }
        Text(
            label,
            color = if (selected) HomePalette.Text else HomePalette.Muted,
            fontSize = 12.sp,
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

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(IdeIcons.arrowBack, contentDescription = "Voltar", tint = HomePalette.Text, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar))
            }
            Column(Modifier.weight(1f)) {
                Text("New Project", color = HomePalette.Text, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                Text("Choose a starting point.", color = HomePalette.Muted, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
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
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filtered, key = { it.id }) { template ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onSelect(template) },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = HomePalette.Surface),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = RoundedCornerShape(14.dp), color = HomePalette.SurfaceRaised) {
                            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                Icon(IdeIcons.code, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.navigation), tint = HomePalette.Green)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(template.title, color = HomePalette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(template.description, color = HomePalette.Muted, fontSize = 13.sp)
                            Text(
                                (template.languages + if (template.languages.any { it.equals("C++", true) || it.equals("C", true) }) listOf("CMake") else emptyList()).joinToString(" · "),
                                color = HomePalette.Green,
                                fontSize = 11.sp,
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
    var packageName by remember(template.id) { mutableStateOf("com.qtcm.myapp") }
    var packageEdited by remember(template.id) { mutableStateOf(false) }
    var minSdk by remember(template.id) { mutableStateOf(ProjectTemplates.supportedMinSdkLevels.first()) }
    var targetSdk by remember(template.id) { mutableStateOf(ProjectTemplates.supportedTargetSdkLevels.last()) }
    var sdkMenuExpanded by remember(template.id) { mutableStateOf(false) }
    var targetSdkMenuExpanded by remember(template.id) { mutableStateOf(false) }
    var error by remember(template.id) { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(IdeIcons.arrowBack, contentDescription = "Voltar", tint = HomePalette.Text, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar))
            }
            Column(Modifier.weight(1f)) {
                Text(template.title, color = HomePalette.Text, fontSize = 25.sp, fontWeight = FontWeight.Medium)
                Text(template.description, color = HomePalette.Muted, fontSize = 13.sp)
            }
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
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
                "Android behavior compatibility level. The current build engine only contains Android platform API ${com.qtcreatormobile.projectmodel.AndroidSdkLevels.COMPILE_SDK}.",
                color = HomePalette.Muted,
                fontSize = 12.sp,
            )

            Text("Compile SDK", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Surface(
                shape = RoundedCornerShape(50),
                color = HomePalette.SurfaceRaised,
            ) {
                Text(
                    "API ${com.qtcreatormobile.projectmodel.AndroidSdkLevels.COMPILE_SDK} · fixed by installed android.jar",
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(48.dp),
            shape = RoundedCornerShape(16.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = HomePalette.Mint,
                contentColor = Color(0xFF052B2B),
            ),
        ) {
            Text("Create project", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
