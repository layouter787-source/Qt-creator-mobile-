package com.amatchstudio.code.ide

import android.icu.text.RelativeDateTimeFormatter
import com.amatchstudio.code.i18n.AppLanguage
import com.amatchstudio.code.i18n.RawText
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.widthIn
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.amatchstudio.code.i18n.Text
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amatchstudio.code.R
import com.amatchstudio.code.projectmodel.ProjectTemplate
import com.amatchstudio.code.projectmodel.ProjectTemplates

/** Cores do ecrã inicial, tiradas do tema escolhido. */
private object HomePalette {
    val Background @Composable get() = MaterialTheme.colorScheme.background
    val Surface @Composable get() = MaterialTheme.colorScheme.surface
    val SurfaceRaised @Composable get() = MaterialTheme.colorScheme.surfaceVariant
    val Text @Composable get() = MaterialTheme.colorScheme.onSurface
    val Muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val Mint @Composable get() = MaterialTheme.colorScheme.primary
    val MintDark @Composable get() = MaterialTheme.colorScheme.primaryContainer
    val Green = IdeColors.Success
    val Purple @Composable get() = MaterialTheme.colorScheme.surfaceVariant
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
    notice: @Composable (Modifier) -> Unit = {},
) {
    var creating by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<ProjectTemplate?>(null) }
    var pendingDelete by remember { mutableStateOf<ProjectEntry?>(null) }
    var projectQuery by remember { mutableStateOf("") }
    var sortByName by remember { mutableStateOf(false) }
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
            Row(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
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
                        existing = state.projects.map { it.name }.toSet(),
                        suggestPackage = suggestPackage,
                        onBack = { selectedTemplate = null },
                        onCreate = onCreate,
                    )
                }
            } else {
                Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = IdeUiMetrics.Layout.homeMaxWidth).fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = IdeUiMetrics.Layout.homeSide, end = 14.dp, top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!wideLayout) AppMark(IdeUiMetrics.Layout.homeActionButton)
                        Text(
                            if (wideLayout) "Projetos" else "AMATCH Studio Code",
                            Modifier.weight(1f), color = HomePalette.Text, style = MaterialTheme.typography.titleLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        HomeIconButton(IdeIcons.refresh, "Atualizar lista", onRefresh)
                    }
                    NewProjectButton(Modifier.padding(horizontal = IdeUiMetrics.Layout.homeSide).padding(top = 18.dp)) {
                        creating = true; selectedTemplate = null
                    }
                    notice(Modifier.padding(horizontal = IdeUiMetrics.Layout.homeSide).padding(top = 14.dp))
                    if (state.projects.isNotEmpty()) {
                        IdeTextField(
                            value = projectQuery,
                            onValueChange = { projectQuery = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = IdeUiMetrics.Layout.homeSide).padding(top = 20.dp),
                            singleLine = true,
                            placeholder = { Text("Procurar projeto") },
                            leadingIcon = { Icon(IdeIcons.search, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) },
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = IdeUiMetrics.Layout.homeSide).padding(top = 12.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            IdeChip(!sortByName, { sortByName = false }, { Text("Recentes  ${visibleProjects.size}") })
                            IdeChip(sortByName, { sortByName = true }, { Text("Por nome") })
                        }
                    }
                }

                if (visibleProjects.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(IdeUiMetrics.Layout.homeSide), contentAlignment = Alignment.TopCenter) {
                        Column(
                            Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(top = 12.dp)
                                .panel().padding(horizontal = 24.dp, vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(if (state.projects.isEmpty()) IdeIcons.folderPlus else IdeIcons.search, null, Modifier.size(40.dp), tint = HomePalette.Mint)
                            Text(if (state.projects.isEmpty()) "Cria o teu primeiro projeto" else "Nenhum projeto encontrado", color = HomePalette.Text, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (state.projects.isEmpty()) "Há modelos em Kotlin, Java, C e C++, prontos a compilar no telemóvel." else "Experimenta outro nome.",
                                color = HomePalette.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = IdeUiMetrics.Layout.homeMaxWidth),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(start = IdeUiMetrics.Layout.homeSide, end = IdeUiMetrics.Layout.homeSide, top = 10.dp, bottom = 20.dp),
                    ) {
                        items(visibleProjects, key = { it.dir.absolutePath }) { entry ->
                            var menu by remember { mutableStateOf(false) }
                            // Premir demoradamente abre as opções; o ícone muda-se no código do projeto.
                            Box(
                                Modifier.fillMaxWidth().panel()
                                    .combinedClickable(onLongClickLabel = "Opções do projeto", onLongClick = { menu = true }) { onOpen(entry) },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.medium), color = HomePalette.SurfaceRaised) {
                                        Box(Modifier.size(IdeUiMetrics.Layout.projectTile), contentAlignment = Alignment.Center) {
                                            ProjectLauncherIcon(entry.launcherIcon)
                                        }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        RawText(entry.name, color = HomePalette.Text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            entry.languages.ifBlank { "Android" } + " · " + relativeTime(entry.modified),
                                            Modifier.padding(top = 1.dp), color = HomePalette.Muted, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Box {
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            DropdownMenuItem(text = { Text("Abrir") }, leadingIcon = { Icon(IdeIcons.folderOpen, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; onOpen(entry) })
                                            DropdownMenuItem(text = { Text("Apagar") }, leadingIcon = { Icon(IdeIcons.delete, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.toolbar)) }, onClick = { menu = false; pendingDelete = entry })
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
        IdeAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Apagar projeto?") },
            text = { Text("“${entry.name}” e todos os seus ficheiros serão apagados. Não é possível desfazer.") },
            confirmButton = { DialogConfirmButton(destructive = true, onClick = { onDelete(entry); pendingDelete = null }) { Text("Apagar") } },
            dismissButton = { DialogDismissButton(onClick = { pendingDelete = null }) { Text("Cancelar") } },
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
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(IdeUiMetrics.Layout.homeNavigation)
            .drawBehind { drawLine(line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeNavItem("Projetos", IdeIcons.folder, selected == "projects", onProjects, Modifier.weight(1f))
        HomeNavItem("Terminal", IdeIcons.terminal, selected == "terminal", onTerminal, Modifier.weight(1f))
        HomeNavItem("Definições", IdeIcons.settings, selected == "settings", onSettings, Modifier.weight(1f))
    }
}

/** Símbolo da app, desenhado a partir do mesmo vetor do ícone. */
@Composable
internal fun AppMark(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_amatch_foreground), contentDescription = null, modifier = Modifier.requiredSize(size * 1.45f))
    }
}

@Composable
private fun ProjectLauncherIcon(icon: android.graphics.Bitmap?) {
    if (icon != null) {
        Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Layout.projectTile))
    } else {
        Icon(IdeIcons.app, contentDescription = null, tint = HomePalette.Mint, modifier = Modifier.size(IdeUiMetrics.Icon.navigation))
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
                .background(HomePalette.Surface)
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.padding(start = 8.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppMark(34.dp)
                Text("AMATCH Studio Code", color = HomePalette.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            HomeSidebarItem("Projetos", IdeIcons.folder, selected = true, onClick = onProjects)
            HomeSidebarItem("Terminal", IdeIcons.terminal, selected = false, onClick = onTerminal)
            HomeSidebarItem("Definições", IdeIcons.settings, selected = false, onClick = onSettings)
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
            .clip(RoundedCornerShape(IdeUiMetrics.Radius.control))
            .background(if (selected) HomePalette.SurfaceRaised else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .selectionCursor(selected, CursorEdge.START)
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

/** A ação principal do ecrã: centrada, cor cheia, e cede um pouco ao toque. */
@Composable
private fun NewProjectButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onPrimary
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, label = "newProjectPress")
    Row(
        modifier.fillMaxWidth().height(IdeUiMetrics.Layout.homePrimaryAction)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(IdeUiMetrics.Radius.card))
            .background(accent)
            .clickable(touch, LocalIndication.current, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(IdeIcons.add, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text("Novo projeto", color = ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun HomeIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(IdeUiMetrics.Layout.homeActionButton).clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable(onClick = onClick),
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
    Column(
        modifier = modifier.fillMaxHeight()
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .selectionCursor(selected, CursorEdge.TOP),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(IdeUiMetrics.Layout.homeNavigationIcon),
            tint = if (selected) HomePalette.Mint else HomePalette.Muted,
        )
        Text(
            label,
            color = if (selected) HomePalette.Text else HomePalette.Muted,
            style = MaterialTheme.typography.labelMedium,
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
    var category by remember { mutableStateOf("Todos") }
    val categories = listOf("Todos", "C/C++", "Várias linguagens", "Java", "Kotlin")
    fun matchesCategory(template: ProjectTemplate, selected: String): Boolean = when (selected) {
        "Todos" -> true
        "C/C++" -> template.languages.any { it.equals("C", true) || it.equals("C++", true) }
        "Várias linguagens" -> template.languages.size > 1
        else -> template.languages.any { it.equals(selected, ignoreCase = true) }
    }
    val filtered = templates.filter { template ->
        val matchesQuery = query.isBlank() ||
            template.title.contains(query, ignoreCase = true) ||
            template.description.contains(query, ignoreCase = true)
        matchesQuery && matchesCategory(template, category)
    }

    Column(modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.topBar),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeIconButton(IdeIcons.arrowBack, "Voltar", onBack)
            Column(Modifier.weight(1f)) {
                Text("Novo projeto", color = HomePalette.Text, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        IdeTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Procurar modelo") },
            leadingIcon = { Icon(IdeIcons.search, contentDescription = null, modifier = Modifier.size(IdeUiMetrics.Icon.standard)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { item ->
                val count = templates.count { matchesCategory(it, item) }
                IdeChip(
                    selected = category == item,
                    onClick = { category = item },
                    label = { Text("$item  $count") },
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(filtered, key = { it.id }) { template ->
                Box(Modifier.fillMaxWidth().panel().clickable(role = Role.Button) { onSelect(template) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.medium), color = HomePalette.SurfaceRaised) {
                            Box(Modifier.size(IdeUiMetrics.Layout.homeTemplateIconTile), contentAlignment = Alignment.Center) {
                                TemplateIcon(template.languages)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(template.title, color = HomePalette.Text, style = MaterialTheme.typography.titleSmall)
                            Text(template.description, color = HomePalette.Muted, style = MaterialTheme.typography.bodySmall)
                            Text(
                                (template.languages + if (template.languages.any { it.equals("C++", true) || it.equals("C", true) }) listOf("CMake") else emptyList()).joinToString(" · "),
                                color = HomePalette.Green,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Os símbolos das linguagens do modelo: um grande, dois na diagonal ou três em triângulo. */
@Composable
private fun TemplateIcon(languages: List<String>) {
    val icons = languages.mapNotNull(::languageIcon).distinct().take(3)
    if (icons.size <= 1) {
        Icon(icons.firstOrNull() ?: IdeIcons.app, null, Modifier.size(IdeUiMetrics.Icon.navigation + 4.dp), tint = if (icons.isEmpty()) HomePalette.Mint else Color.Unspecified)
        return
    }
    val places = if (icons.size == 2) listOf(Alignment.TopStart, Alignment.BottomEnd) else listOf(Alignment.TopCenter, Alignment.BottomStart, Alignment.BottomEnd)
    Box(Modifier.size(36.dp)) {
        icons.zip(places).forEach { (icon, place) -> Icon(icon, null, Modifier.align(place).size(if (icons.size == 2) 20.dp else 17.dp), tint = Color.Unspecified) }
    }
}

/** Usa o formatador do Android, que conhece a gramática de cada língua. */
private fun relativeTime(time: Long): String {
    val locale = java.util.Locale.forLanguageTag(AppLanguage.current)
    val minutes = (System.currentTimeMillis() - time).coerceAtLeast(0) / 60_000
    val formatter = RelativeDateTimeFormatter.getInstance(locale)
    fun ago(count: Long, unit: RelativeDateTimeFormatter.RelativeUnit) = formatter.format(count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
    return when {
        minutes < 1 -> formatter.format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
        minutes < 60 -> ago(minutes, RelativeDateTimeFormatter.RelativeUnit.MINUTES)
        minutes < 24 * 60 -> ago(minutes / 60, RelativeDateTimeFormatter.RelativeUnit.HOURS)
        minutes < 30 * 24 * 60 -> ago(minutes / (24 * 60), RelativeDateTimeFormatter.RelativeUnit.DAYS)
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, locale).format(java.util.Date(time))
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
    35 -> "Android 15"
    36 -> "Android 16"
    37 -> "Android 17"
    else -> "Android API $api"
}

@Composable
private fun NewProjectFlow(
    template: ProjectTemplate,
    existing: Set<String>,
    suggestPackage: (String) -> String,
    onBack: () -> Unit,
    onCreate: (String, String, String, Int, Int) -> String?,
) {
    val free = remember(template.id) { firstFreeName("MyApp", existing) }
    var name by remember(template.id) { mutableStateOf(free) }
    var packageName by remember(template.id) { mutableStateOf(suggestPackage(free)) }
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
                Text(template.title, color = HomePalette.Text, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            IdeTextField(
                value = name,
                onValueChange = {
                    name = it
                    if (!packageEdited) packageName = suggestPackage(it)
                    error = null
                },
                label = { Text("Nome do projeto") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            )
            IdeTextField(
                value = packageName,
                onValueChange = { packageName = it; packageEdited = true; error = null },
                label = { Text("Nome do pacote") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Linguagens", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                template.languages.forEach { language ->
                    Surface(shape = RoundedCornerShape(IdeUiMetrics.Radius.control), color = HomePalette.MintDark) {
                        Text(language, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = HomePalette.Mint)
                    }
                }
            }

            Text("SDK mínimo", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Box {
                Surface(
                    modifier = Modifier.clickable { sdkMenuExpanded = true },
                    shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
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
                "A versão de Android mais antiga onde a app pode ser instalada.",
                color = HomePalette.Muted,
                fontSize = 12.sp,
            )

            Text("SDK alvo", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Box {
                Surface(
                    modifier = Modifier.clickable { targetSdkMenuExpanded = true },
                    shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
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
                "A versão de Android a cujo comportamento a app se adapta.",
                color = HomePalette.Muted,
                fontSize = 12.sp,
            )

            Text("SDK de compilação", color = HomePalette.Muted, fontWeight = FontWeight.SemiBold)
            Surface(
                shape = RoundedCornerShape(IdeUiMetrics.Radius.control),
                color = HomePalette.SurfaceRaised,
            ) {
                Text(
                    "API ${com.amatchstudio.code.projectmodel.AndroidSdkLevels.COMPILE_SDK} · incluído na app",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    color = HomePalette.Text,
                )
            }
            if (template.languages.any { it.equals("C++", true) || it.equals("C", true) }) {
                Text("O código nativo fica em src/native/ e compila com o CMakeLists.txt.", color = HomePalette.Muted, fontSize = 12.sp)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        }
        IdeButton(
            onClick = {
                val result = onCreate(template.id, name.trim(), packageName.trim(), minSdk, targetSdk)
                if (result != null) error = result
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(44.dp),
        ) {
            Text("Criar projeto", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** "MyApp", ou "MyApp2" e seguintes se já houver projetos com esse nome. */
internal fun firstFreeName(base: String, taken: Set<String>): String {
    val used = taken.mapTo(mutableSetOf()) { it.lowercase() }
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else base + it }.first { it.lowercase() !in used }
}
