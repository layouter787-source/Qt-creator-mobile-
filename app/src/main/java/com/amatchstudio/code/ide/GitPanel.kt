package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.amatchstudio.code.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

internal fun openWebPage(context: Context, url: String) {
    if (!url.startsWith("https://")) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private enum class GitDialog { BRANCHES, PUBLISH, PULL_REQUEST }

/** Controlo de versões do projeto aberto. */
@Composable
internal fun GitPanel(project: File?, onOpenGitHub: () -> Unit, onFilesChanged: () -> Unit, modifier: Modifier = Modifier, model: GitViewModel = viewModel(), gitHub: GitHubViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val account by gitHub.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var commitMessage by rememberSaveable(project?.path) { mutableStateOf("") }
    var dialog by remember { mutableStateOf<GitDialog?>(null) }
    LaunchedEffect(project) { model.open(project) }

    var seenRevision by remember { mutableStateOf(state.filesRevision) }
    LaunchedEffect(state.filesRevision) {
        if (state.filesRevision != seenRevision) { seenRevision = state.filesRevision; onFilesChanged() }
    }

    val overview = state.overview
    val busy = state.activity != null
    // O texto só se apaga quando o commit foi mesmo criado.
    LaunchedEffect(overview?.commits?.firstOrNull()?.hash) {
        if (overview?.commits?.firstOrNull()?.subject == commitMessage.trim().lineSequence().firstOrNull()) commitMessage = ""
    }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.message?.let { message -> item(key = "message") { MessagePanel(message, model::dismissMessage) } }
        when {
            state.installProgress != null -> item {
                ToolEmpty(IdeIcons.download, "A instalar o Git", "Só acontece uma vez. Podes continuar a programar.") {
                    LinearProgressIndicator(progress = { state.installProgress ?: 0f }, modifier = Modifier.fillMaxWidth())
                }
            }
            !state.installed -> item {
                ToolEmpty(IdeIcons.gitBranch, "Falta instalar o Git", "É preciso uma ligação à Internet para o descarregar.") {
                    ToolButton("Instalar o Git", model::install, Modifier.fillMaxWidth(), IdeIcons.download, primary = true)
                }
            }
            project == null -> item { ToolEmpty(IdeIcons.gitBranch, "Nenhum projeto aberto", "Abre um projeto para ver as alterações dele.") }
            !state.loaded -> item { Text("A ler o repositório…", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            overview == null -> item {
                ToolEmpty(IdeIcons.gitBranch, "Guarda o histórico deste projeto", "Com um repositório podes voltar atrás, trabalhar em branches e enviar para o GitHub.") {
                    ToolButton(state.activity?.let { "$it…" } ?: "Criar repositório", model::initialize, Modifier.fillMaxWidth(), IdeIcons.add, primary = true, enabled = !busy)
                }
            }
            else -> {
                item(key = "branch") {
                    ToolPanel {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).clickable { dialog = GitDialog.BRANCHES },
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconTile(IdeIcons.gitBranch)
                            Column(Modifier.weight(1f)) {
                                RawText(overview.branch, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(state.activity?.let { "$it…" } ?: syncText(overview), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(IdeIcons.caretDown, "Mudar de branch", Modifier.size(IdeUiMetrics.Icon.toolbar), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ToolButtonRow {
                            val linked = overview.remoteUrl != null
                            ToolAction("Receber", IdeIcons.download, model::pull, Modifier.weight(1f), enabled = linked && !busy)
                            ToolAction("Enviar", IdeIcons.arrowUp, model::push, Modifier.weight(1f), enabled = linked && !busy)
                            ToolAction("Atualizar", IdeIcons.refresh, model::refresh, Modifier.weight(1f), enabled = !busy)
                        }
                        val repository = overview.remoteUrl?.let(GitHubClient::repositoryOf)
                        ToolButtonRow {
                            when {
                                account.user == null -> ToolButton("Ligar ao GitHub", onOpenGitHub, Modifier.weight(1f), IdeIcons.share)
                                overview.remoteUrl == null -> ToolButton("Publicar no GitHub", { dialog = GitDialog.PUBLISH }, Modifier.weight(1f), IdeIcons.share, enabled = !busy)
                                repository != null -> {
                                    ToolButton("Ver no GitHub", { openWebPage(context, "https://github.com/$repository") }, Modifier.weight(1f), IdeIcons.share)
                                    ToolButton("Pull request", { dialog = GitDialog.PULL_REQUEST }, Modifier.weight(1f), IdeIcons.gitBranch, enabled = !busy)
                                }
                                else -> Text("Ligado a outro servidor Git.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item(key = "commit") {
                    ToolPanel {
                        IdeTextField(
                            value = commitMessage, onValueChange = { commitMessage = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Mensagem do commit") }, placeholder = { Text("O que mudou?") },
                        )
                        val count = overview.changes.count { it.isStaged }.takeIf { it > 0 } ?: overview.changes.size
                        ToolButton(
                            if (count == 0) "Sem alterações" else if (count == 1) "Criar commit com 1 ficheiro" else "Criar commit com $count ficheiros",
                            { model.commit(commitMessage) }, Modifier.fillMaxWidth(), IdeIcons.check, primary = true,
                            enabled = !busy && count > 0 && commitMessage.isNotBlank(),
                        )
                    }
                }
                if (overview.changes.isNotEmpty()) {
                    val all = overview.changes.all { it.isStaged && !it.hasUnstaged }
                    item(key = "changes") {
                        ToolHeading("Alterações (${overview.changes.size})", if (all) "Nenhum" else "Escolher todos") { if (!busy) model.toggleAll(!all) }
                    }
                    item(key = "files") {
                        Column(Modifier.fillMaxWidth().panel()) {
                            overview.changes.take(MAX_ROWS).forEachIndexed { index, change ->
                                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                ChangeRow(change, enabled = !busy, onToggle = { model.toggle(change) }, onClick = { model.showDiff(change) })
                            }
                            if (overview.changes.size > MAX_ROWS) {
                                Text("Mais ${overview.changes.size - MAX_ROWS} ficheiros", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (overview.commits.isNotEmpty()) {
                    item(key = "history") { ToolHeading("Commits recentes") }
                    item(key = "commits") {
                        Column(Modifier.fillMaxWidth().panel()) {
                            overview.commits.forEachIndexed { index, commit ->
                                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                ToolRow(commit.subject, "${commit.hash} · ${commit.author}", verbatim = true, onClick = { copyToClipboard(context, "commit", commit.hash) }, leading = {
                                    Box(Modifier.size(9.dp).border(2.dp, if (index < overview.ahead) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp)))
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    state.diff?.let { (change, text) -> DiffDialog(change, text, model::closeDiff) }
    if (state.needsIdentity) IdentityDialog(model::setIdentity, model::dismissIdentity)
    when (dialog) {
        GitDialog.BRANCHES -> overview?.let { BranchDialog(it, model::switchBranch, model::createBranch) { dialog = null } }
        GitDialog.PUBLISH -> PublishDialog(project?.name.orEmpty(), model::publish) { dialog = null }
        GitDialog.PULL_REQUEST -> PullRequestDialog(overview?.commits?.firstOrNull()?.subject.orEmpty(), model::createPullRequest) { dialog = null }
        null -> Unit
    }
}

private const val MAX_ROWS = 200

private fun syncText(overview: GitOverview): String = when {
    overview.remoteUrl == null -> "Só neste aparelho"
    overview.upstream == null -> "Branch ainda não enviada"
    overview.ahead == 0 && overview.behind == 0 -> "Igual a ${overview.upstream}"
    else -> listOfNotNull(
        overview.ahead.takeIf { it > 0 }?.let { "$it para enviar" },
        overview.behind.takeIf { it > 0 }?.let { "$it para receber" },
    ).joinToString(" · ")
}

@Composable
private fun MessagePanel(message: GitMessage, onDismiss: () -> Unit) {
    val color = if (message.failed) MaterialTheme.colorScheme.error else IdeColors.Success
    Column(
        Modifier.fillMaxWidth().panel().border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(IdeUiMetrics.Radius.card)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(if (message.failed) IdeIcons.error else IdeIcons.check, null, Modifier.size(IdeUiMetrics.Icon.toolbar), tint = color)
            Text(message.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Icon(IdeIcons.close, "Fechar aviso", Modifier.clip(RoundedCornerShape(IdeUiMetrics.Radius.small)).clickable(onClick = onDismiss).padding(6.dp).size(IdeUiMetrics.Icon.small))
        }
        if (message.detail.isNotBlank()) {
            SelectionContainer {
                RawText(message.detail, Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ChangeRow(change: GitChange, enabled: Boolean, onToggle: () -> Unit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clickable(enabled = enabled, role = Role.Checkbox, onClickLabel = "Incluir no commit", onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(5.dp)
            Box(
                Modifier.size(20.dp).clip(shape).background(if (change.isStaged) colors.primary else Color.Transparent)
                    .border(1.5.dp, if (change.isStaged) colors.primary else colors.outline, shape),
                contentAlignment = Alignment.Center,
            ) { if (change.isStaged) Icon(if (change.hasUnstaged) IdeIcons.moreHorizontal else IdeIcons.check, "Incluído", Modifier.size(14.dp), tint = colors.onPrimary) }
        }
        Row(
            Modifier.weight(1f).height(48.dp).clickable(onClick = onClick).padding(end = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            FileTypeIcon(change.path.substringAfterLast('/'))
            Column(Modifier.weight(1f)) {
                Text(change.path.substringAfterLast('/'), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val folder = change.path.substringBeforeLast('/', "")
                if (folder.isNotEmpty()) Text(folder, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.StartEllipsis)
            }
            val (label, color) = when (change.letter) {
                'N', 'A' -> "novo" to IdeColors.Success
                'D' -> "apagado" to IdeColors.Error
                'R' -> "mudou de nome" to IdeColors.Info
                'U' -> "conflito" to IdeColors.Error
                else -> "alterado" to IdeColors.Warning
            }
            Text(label, color = color, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DiffDialog(change: GitChange, text: String, onClose: () -> Unit) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val shown = remember(text) {
        buildAnnotatedString {
            // O cabeçalho repete o nome do ficheiro e não diz nada de novo.
            text.lineSequence().dropWhile { !it.startsWith("@@") && text.contains("\n@@") }.take(3_000).forEach { line ->
                val color = when {
                    line.startsWith("+") -> IdeColors.Success
                    line.startsWith("-") -> IdeColors.Error
                    line.startsWith("@@") -> IdeColors.Info
                    else -> dim
                }
                withStyle(SpanStyle(color = color)) { append(line); append('\n') }
            }
        }
    }
    IdeAlertDialog(
        onDismissRequest = onClose,
        title = { Text(change.path.substringAfterLast('/')) },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(IdeUiMetrics.Radius.control)).background(IdeColors.Terminal).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                SelectionContainer { Text(shown, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp, softWrap = false) }
            }
        },
        confirmButton = { DialogConfirmButton(onClick = onClose) { Text("Fechar") } },
    )
}

@Composable
private fun BranchDialog(overview: GitOverview, onSwitch: (String) -> Unit, onCreate: (String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    IdeAlertDialog(
        onDismissRequest = onClose,
        title = { Text("Branches") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).panel().verticalScroll(rememberScrollState())) {
                    (overview.branches.ifEmpty { listOf(overview.branch) }).forEach { branch ->
                        val current = branch == overview.branch
                        Row(
                            Modifier.fillMaxWidth().height(IdeUiMetrics.Layout.touchTarget).clickable(enabled = !current) { onSwitch(branch); onClose() }
                                .selectionCursor(current, CursorEdge.START).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RawText(branch, Modifier.weight(1f), maxLines = 1, color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            if (current) Icon(IdeIcons.check, "Atual", Modifier.size(IdeUiMetrics.Icon.small), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                IdeTextField(value = name, onValueChange = { name = it }, label = { Text("Nova branch") }, placeholder = { Text("novidade/ecra-inicial") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { DialogConfirmButton(onClick = { onCreate(name.trim()); onClose() }, enabled = name.isNotBlank()) { Text("Criar") } },
        dismissButton = { DialogDismissButton(onClick = onClose) { Text("Fechar") } },
    )
}

@Composable
private fun PublishDialog(suggested: String, onPublish: (String, Boolean) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(suggested.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-')) }
    var isPrivate by remember { mutableStateOf(true) }
    IdeAlertDialog(
        onDismissRequest = onClose,
        title = { Text("Publicar no GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                IdeTextField(value = name, onValueChange = { name = it }, label = { Text("Nome do repositório") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Repositório privado")
                        Text(if (isPrivate) "Só tu e quem convidares o veem" else "Qualquer pessoa o pode ver", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IdeSwitch(isPrivate, { isPrivate = it })
                }
            }
        },
        confirmButton = { DialogConfirmButton(onClick = { onPublish(name, isPrivate); onClose() }, enabled = Regex("[A-Za-z0-9._-]{1,100}").matches(name)) { Text("Publicar") } },
        dismissButton = { DialogDismissButton(onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
private fun PullRequestDialog(suggested: String, onCreate: (String, String) -> Unit, onClose: () -> Unit) {
    var title by remember { mutableStateOf(suggested) }
    var body by remember { mutableStateOf("") }
    IdeAlertDialog(
        onDismissRequest = onClose,
        title = { Text("Abrir pull request") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("A branch atual é enviada e comparada com a principal do repositório.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IdeTextField(value = title, onValueChange = { title = it }, label = { Text("Título") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(value = body, onValueChange = { body = it }, label = { Text("Descrição") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { DialogConfirmButton(onClick = { onCreate(title, body); onClose() }, enabled = title.isNotBlank()) { Text("Abrir") } },
        dismissButton = { DialogDismissButton(onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
private fun IdentityDialog(onSave: (String, String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    IdeAlertDialog(
        onDismissRequest = onClose,
        title = { Text("Quem assina os commits?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("O Git guarda estes dados em cada commit. Quem vir o repositório também os vê.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IdeTextField(value = name, onValueChange = { name = it }, label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                IdeTextField(value = email, onValueChange = { email = it }, label = { Text("E-mail") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { DialogConfirmButton(onClick = { onSave(name, email) }, enabled = name.isNotBlank() && '@' in email) { Text("Guardar e criar commit") } },
        dismissButton = { DialogDismissButton(onClick = onClose) { Text("Cancelar") } },
    )
}
