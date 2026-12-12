package com.qtcreatormobile.app.ide

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qtcreatormobile.projectmodel.AndroidSdkSupport
import com.qtcreatormobile.projectmodel.ProjectTemplates
import java.text.DateFormat
import java.util.Date

@Composable
fun IdeHomeScreen(
    state: IdeUiState,
    onOpen: (ProjectEntry) -> Unit,
    onDelete: (ProjectEntry) -> Unit,
    onCreate: (templateId: String, name: String, packageName: String, minSdk: Int, targetSdk: Int, compileSdk: Int) -> String?,
    suggestPackage: (String) -> String,
    onSettings: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ProjectEntry?>(null) }

    if (creating) {
        NewProjectScreen(
            suggestPackage = suggestPackage,
            onCreate = onCreate,
            onDismiss = { creating = false },
        )
        return
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Qt Creator Mobile", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("Ambiente de desenvolvimento Android", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onSettings) {
                    AppIcon(AppSymbol.Settings, contentDescription = "Configurações")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Projetos recentes", style = MaterialTheme.typography.titleLarge)
                    Text("${state.projects.size} projeto(s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = { creating = true }) {
                    AppIcon(AppSymbol.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Novo")
                }
            }

            if (state.projects.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppIcon(AppSymbol.FolderOpen, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Nenhum projeto criado", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Crie um projeto Android, Kotlin, Java ou C++ para começar a desenvolver.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = { creating = true }) {
                            AppIcon(AppSymbol.Add, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Criar primeiro projeto")
                        }
                    }
                }
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                ) {
                    items(count = state.projects.size, key = { index -> state.projects[index].dir.absolutePath }) { index ->
                        val entry = state.projects[index]
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { onOpen(entry) },
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(13.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(46.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        AppIcon(AppSymbol.Code, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                }
                                Spacer(Modifier.size(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(entry.languages.ifBlank { "Projeto Android" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    Text(
                                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.modified)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { pendingDelete = entry }) {
                                    AppIcon(AppSymbol.Delete, contentDescription = "Excluir projeto")
                                }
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
            title = { Text("Excluir projeto?") },
            text = { Text("\"${entry.name}\" e todos os seus arquivos serão apagados. Não dá para desfazer.") },
            confirmButton = { TextButton(onClick = { onDelete(entry); pendingDelete = null }) { Text("Excluir") } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun NewProjectScreen(
    suggestPackage: (String) -> String,
    onCreate: (String, String, String, Int, Int, Int) -> String?,
    onDismiss: () -> Unit,
) {
    var template by remember { mutableStateOf(ProjectTemplates.KOTLIN_CPP) }
    var selectedLanguages by remember { mutableStateOf(setOf("Kotlin", "C++")) }
    val matchingTemplate = ProjectTemplates.all.firstOrNull { it.languages.toSet() == selectedLanguages }
    var name by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf("") }
    var pkgEdited by remember { mutableStateOf(false) }
    var minSdk by remember { mutableStateOf(26) }
    var targetSdk by remember { mutableStateOf(36) }
    var compileSdk by remember { mutableStateOf(AndroidSdkSupport.DEFAULT_COMPILE_API) }
    var error by remember { mutableStateOf<String?>(null) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) { AppIcon(AppSymbol.ArrowBack, contentDescription = "Voltar") }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Novo projeto", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Configure o projeto inicial", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Modelos de projeto", style = MaterialTheme.typography.titleMedium)
                    Text("Escolha a estrutura e as linguagens que pretende usar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                ProjectTemplates.all.forEach { item ->
                    val selected = template == item.id
                    val icon = when (item.id) {
                        ProjectTemplates.CPP_NATIVE -> AppSymbol.Terminal
                        ProjectTemplates.JAVA, ProjectTemplates.KOTLIN -> AppSymbol.Android
                        ProjectTemplates.JAVA_CPP, ProjectTemplates.KOTLIN_CPP, ProjectTemplates.KOTLIN_JAVA_CPP -> AppSymbol.Code
                        else -> AppSymbol.DataObject
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            template = item.id
                            selectedLanguages = item.languages.toSet()
                            error = null
                        },
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            if (selected) 1.5.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f) else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.size(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(item.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (selected) AppIcon(AppSymbol.CheckCircle, contentDescription = "Selecionado", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Linguagens do projecto", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "O compilador e escolhido automaticamente a partir destas linguagens e dos ficheiros criados em src/.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("C++", "Java", "Kotlin").forEach { language ->
                            FilterChip(
                                selected = language in selectedLanguages,
                                onClick = {
                                    val next = if (language in selectedLanguages) {
                                        if (selectedLanguages.size > 1) selectedLanguages - language else selectedLanguages
                                    } else {
                                        selectedLanguages + language
                                    }
                                    selectedLanguages = next
                                    val match = ProjectTemplates.all.firstOrNull { it.languages.toSet() == next }
                                    if (match != null) {
                                        template = match.id
                                        error = null
                                    } else {
                                        error = "Essa combinação ainda não tem um modelo inicial."
                                    }
                                },
                                label = { Text(language) },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Detalhes do projeto", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            if (!pkgEdited) pkg = if (it.isBlank()) "" else suggestPackage(it)
                            error = null
                        },
                        label = { Text("Nome do projeto") },
                        placeholder = { Text("MeuProjeto") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pkg,
                        onValueChange = { pkg = it; pkgEdited = true; error = null },
                        label = { Text("Nome do pacote") },
                        placeholder = { Text("com.exemplo.meuprojeto") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Compile SDK", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Versão da plataforma Android cujas APIs serão usadas durante a compilação.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        (AndroidSdkSupport.MIN_COMPILE_API..AndroidSdkSupport.MAX_STABLE_API).forEach { api ->
                            FilterChip(
                                selected = compileSdk == api,
                                onClick = {
                                    compileSdk = api
                                    targetSdk = targetSdk.coerceAtMost(api).coerceAtLeast(minSdk)
                                },
                                label = { Text("API $api") },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SDK mínimo", style = MaterialTheme.typography.titleMedium)
                    Text("Versão mínima do Android que o aplicativo poderá suportar.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(26, 28, 29, 30, 33, 34, 35, 36).filter { it <= compileSdk }.forEach { api ->
                            FilterChip(
                                selected = minSdk == api,
                                onClick = {
                                    minSdk = api
                                    targetSdk = targetSdk.coerceAtLeast(api).coerceAtMost(compileSdk)
                                },
                                label = { Text("API $api") },
                            )
                        }
                    }
                    Text("Este compilador suporta atualmente API 26–36.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SDK de destino", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Define o nível de comportamento Android usado pelo projeto. Deve estar entre minSdk e compileSdk.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val targetOptions = listOf(26, 28, 29, 30, 33, 34, 35, 36).filter { it >= minSdk && it <= compileSdk }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        targetOptions.forEach { api ->
                            val androidVersion = when (api) {
                                26 -> "8.0"
                                28 -> "9"
                                29 -> "10"
                                30 -> "11"
                                33 -> "13"
                                34 -> "14"
                                35 -> "15"
                                36 -> "16"
                                else -> ""
                            }
                            FilterChip(
                                selected = targetSdk == api,
                                onClick = { targetSdk = api },
                                label = { Text("API $api · Android $androidVersion") },
                            )
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(8.dp))
            }

            Surface(tonalElevation = 2.dp, color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Button(
                        onClick = {
                            val selectedTemplate = matchingTemplate
                            if (selectedTemplate == null) {
                                error = "Escolha uma combinação de linguagens suportada."
                            } else {
                                val result = onCreate(selectedTemplate.id, name, pkg, minSdk, targetSdk, compileSdk)
                                if (result == null) onDismiss() else error = result
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = name.isNotBlank() && pkg.isNotBlank() && matchingTemplate != null,
                        contentPadding = PaddingValues(vertical = 15.dp),
                    ) {
                        AppIcon(AppSymbol.Add, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Criar projeto")
                    }
                }
            }
        }
    }
}
