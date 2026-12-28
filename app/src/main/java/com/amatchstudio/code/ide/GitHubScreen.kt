package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.RawText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

/** A conta do GitHub: ligar, partilhar com os agentes e trabalhar com os repositórios. */
@Composable
internal fun GitHubScreen(onOpenProject: (File) -> Unit, onBack: () -> Unit, model: GitHubViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val opened = state.opened
    androidx.activity.compose.BackHandler(enabled = opened != null) { model.open(null) }
    ScreenScaffold(opened?.name ?: "GitHub", onBack = { if (opened != null) model.open(null) else onBack() }) {
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let {
            ToolPanel { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        }
        when {
            state.user == null -> SignIn(state, model)
            opened != null -> RepositoryView(opened, state, model, onOpenProject)
            else -> AccountView(state, model, onOpenProject)
        }
    }
}

@Composable
private fun SignIn(state: GitHubUiState, model: GitHubViewModel) {
    val context = LocalContext.current
    var token by remember { mutableStateOf("") }
    ToolEmpty(IdeIcons.gitBranch, "Liga a tua conta do GitHub", "Clona e publica projetos, abre pull requests e dá aos agentes o mesmo acesso que tu tens.")
    val code = state.code
    if (state.deviceLogin) {
        ToolPanel {
            if (code == null) {
                ToolButton("Entrar com o GitHub", { model.signInWithBrowser { openWebPage(context, it) } }, Modifier.fillMaxWidth(), primary = true, enabled = !state.busy)
            } else {
                Text("Escreve este código na página do GitHub:", color = MaterialTheme.colorScheme.onSurfaceVariant)
                RawText(code.userCode, fontFamily = FontFamily.Monospace, fontSize = 30.sp, letterSpacing = 2.sp, color = MaterialTheme.colorScheme.primary)
                ToolButtonRow {
                    ToolButton("Copiar código", { copyToClipboard(context, "código", code.userCode) }, Modifier.weight(1f), IdeIcons.copy)
                    ToolButton("Abrir página", { openWebPage(context, code.verificationUrl) }, Modifier.weight(1f), IdeIcons.share)
                }
                ToolButton("Cancelar", model::cancelSignIn, Modifier.fillMaxWidth())
            }
        }
        ToolHeading("Ou usa um token")
    }
    ToolPanel {
        Step(1, "Cria um token no GitHub. A página já abre com as permissões certas; só tens de confirmar em baixo.")
        ToolButton("Criar token no GitHub", { openWebPage(context, GitHubClient.tokenPageUrl) }, Modifier.fillMaxWidth(), IdeIcons.key)
        Step(2, "Copia o token e cola-o aqui.")
        IdeTextField(
            value = token, onValueChange = { token = it.trim() }, label = { Text("Token") }, placeholder = { Text("ghp_…") }, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        )
        ToolButton("Ligar conta", { model.signInWithToken(token); token = "" }, Modifier.fillMaxWidth(), IdeIcons.check, primary = true, enabled = token.isNotBlank() && !state.busy)
    }
    Text("O token fica cifrado neste aparelho e só é enviado ao GitHub.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Step(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$number", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AccountView(state: GitHubUiState, model: GitHubViewModel, onOpenProject: (File) -> Unit) {
    val user = state.user ?: return
    var query by remember { mutableStateOf("") }
    var confirmSignOut by remember { mutableStateOf(false) }
    LaunchedEffect(user.login) { if (state.repositories.isEmpty()) model.loadRepositories() }
    ToolPanel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(IdeIcons.check)
            Column(Modifier.weight(1f)) {
                RawText(user.name, style = MaterialTheme.typography.titleMedium)
                Text("@${user.login}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ToolButton("Desligar", { confirmSignOut = true })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Agentes e terminal usam esta conta", style = MaterialTheme.typography.labelLarge)
                Text(
                    "O Claude Code e os outros agentes passam a ler e alterar os teus repositórios. Vale para as sessões que abrires a seguir.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IdeSwitch(state.sharedWithAgents, model::shareWithAgents)
        }
        val missing = GitHubClient.SCOPES.filter { it !in user.scopes }
        if (user.scopes.isNotEmpty() && missing.isNotEmpty()) {
            Text("Ao token faltam permissões: ${missing.joinToString(", ")}. Algumas ações vão ser recusadas.", style = MaterialTheme.typography.bodySmall, color = IdeColors.Warning)
        }
    }
    ToolHeading("Repositórios", "Atualizar", model::loadRepositories)
    IdeTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Procurar repositório") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    val shown = state.repositories.filter { query.isBlank() || it.fullName.contains(query.trim(), ignoreCase = true) }
    if (shown.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().panel()) {
            shown.forEachIndexed { index, repository ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToolRow(
                    repository.name,
                    listOf(repository.owner, repository.description).filter(String::isNotBlank).joinToString(" · "),
                    verbatim = true, onClick = { model.open(repository) },
                    leading = {
                        val icon = languageIcon(repository.language)
                        Icon(icon ?: IdeIcons.folder, null, Modifier.size(IdeUiMetrics.Icon.standard), tint = if (icon != null) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                ) {
                    if (repository.isPrivate) Icon(IdeIcons.lock, "Privado", Modifier.size(IdeUiMetrics.Icon.small), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.cloning == repository.fullName) Text("A clonar…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Icon(IdeIcons.caretRight, null, Modifier.size(IdeUiMetrics.Icon.toolbar), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    } else if (!state.busy) {
        Text("Nenhum repositório encontrado.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (state.hasMore) ToolButton("Mostrar mais", model::loadMore, Modifier.fillMaxWidth(), enabled = !state.busy)

    if (confirmSignOut) {
        IdeAlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Desligar a conta?") },
            text = { Text("O token é apagado deste aparelho. Os projetos ficam. Para o anular de vez, apaga-o também nas definições do GitHub.") },
            confirmButton = { DialogConfirmButton(onClick = { confirmSignOut = false; model.signOut() }, destructive = true) { Text("Desligar") } },
            dismissButton = { DialogDismissButton(onClick = { confirmSignOut = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun RepositoryView(repository: GitHubRepository, state: GitHubUiState, model: GitHubViewModel, onOpenProject: (File) -> Unit) {
    val context = LocalContext.current
    ToolPanel {
        RawText(repository.fullName, style = MaterialTheme.typography.titleSmall)
        Text(
            listOf(if (repository.isPrivate) "Privado" else "Público", repository.language, "branch ${repository.defaultBranch}").filter(String::isNotBlank).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (repository.description.isNotBlank()) RawText(repository.description, style = MaterialTheme.typography.bodyMedium)
        val local = remember(repository, state.cloning) { model.projectFor(repository).takeIf(File::isDirectory) }
        ToolButtonRow {
            if (local != null) ToolButton("Abrir projeto", { onOpenProject(local) }, Modifier.weight(1f), IdeIcons.folderOpen, primary = true)
            else ToolButton(if (state.cloning == null) "Clonar" else "A clonar…", { model.clone(repository, onOpenProject) }, Modifier.weight(1f), IdeIcons.download, primary = true, enabled = state.cloning == null && !state.busy)
            ToolButton("Ver no GitHub", { openWebPage(context, repository.webUrl) }, Modifier.weight(1f), IdeIcons.share)
        }
    }
    ToolTabs(GitHubSection.entries, state.section, model::show, { it.label })
    val items = state.items
    when {
        items == null -> Unit
        items.isEmpty() -> Text("Ainda não há nada aqui.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Column(Modifier.fillMaxWidth().panel()) {
            items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToolRow(item.title, item.detail, verbatim = true, onClick = { openWebPage(context, item.webUrl) }, leading = {
                    Icon(
                        when (state.section) { GitHubSection.PULLS -> IdeIcons.gitBranch; GitHubSection.ISSUES -> IdeIcons.info; GitHubSection.ACTIONS -> IdeIcons.play },
                        null, Modifier.size(IdeUiMetrics.Icon.toolbar), tint = stateColor(item.state),
                    )
                }) { StateLabel(item.state, stateColor(item.state)) }
            }
        }
    }
}
