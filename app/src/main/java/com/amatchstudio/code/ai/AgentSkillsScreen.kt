package com.amatchstudio.code.ai

import com.amatchstudio.code.ide.IdeUiMetrics
import com.amatchstudio.code.ide.IdeAlertDialog
import com.amatchstudio.code.ide.DialogConfirmButton
import com.amatchstudio.code.ide.DialogDismissButton
import com.amatchstudio.code.ide.IdeTextField
import com.amatchstudio.code.ide.IdeIcons
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.amatchstudio.code.ide.IdeButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amatchstudio.code.i18n.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.ide.IdeTextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentSkillsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { AgentSkillStore(context) }
    var skills by remember { mutableStateOf(store.listSkills()) }
    var creating by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AgentSkill?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Skills do agente") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(IdeIcons.arrowBack, contentDescription = "Voltar")
                    }
                },
                actions = {
                    IconButton(onClick = { creating = true; error = null }) {
                        Icon(IdeIcons.add, contentDescription = "Criar skill")
                    }
                },
            )
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "As skills são instruções reutilizáveis em SKILL.md. O agente abre a que servir para a tarefa; para escolheres tu, escreve /nome no chat. Também ficam instaladas nos agentes do terminal.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Integradas", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(skills.filter { it.builtIn }, key = { it.name }) { skill ->
                    SkillCard(skill = skill, onClick = { selected = skill }, onDelete = null)
                }
                item {
                    Text("Criadas por ti", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                val custom = skills.filterNot { it.builtIn }
                if (custom.isEmpty()) {
                    item {
                        Text(
                            "Ainda não criaste skills. Usa + para criar a primeira.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                    }
                } else {
                    items(custom, key = { it.name }) { skill ->
                        SkillCard(
                            skill = skill,
                            onClick = { selected = skill },
                            onDelete = {
                                if (store.deleteSkill(skill.name)) skills = store.listSkills()
                            },
                        )
                    }
                }
            }
            IdeButton(onClick = { creating = true; error = null }, modifier = Modifier.fillMaxWidth()) {
                Icon(IdeIcons.add, contentDescription = null)
                Text("  Criar skill")
            }
        }
    }

    if (creating) {
        CreateSkillDialog(
            error = error,
            onDismiss = { creating = false; error = null },
            onCreate = { name, description, instructions ->
                runCatching { store.createSkill(name, description, instructions) }
                    .onSuccess {
                        skills = store.listSkills()
                        creating = false
                        error = null
                    }
                    .onFailure { error = it.message ?: "Não foi possível guardar a skill." }
            },
        )
    }

    selected?.let { skill ->
        IdeAlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(skill.name) },
            text = {
                Column(
                    Modifier.fillMaxWidth().height(360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(skill.description, style = MaterialTheme.typography.bodyMedium)
                    Text(if (skill.builtIn) "Skill integrada" else "Skill local · SKILL.md", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(skill.instructions, style = MaterialTheme.typography.bodySmall)
                    if (!skill.builtIn) {
                        Text(
                            skill.file?.absolutePath.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = { DialogConfirmButton(onClick = { selected = null }) { Text("Fechar") } },
        )
    }
}

@Composable
private fun SkillCard(skill: AgentSkill, onClick: () -> Unit, onDelete: (() -> Unit)?) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(IdeUiMetrics.Radius.card),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(skill.name, style = MaterialTheme.typography.titleSmall)
                Text(skill.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(IdeIcons.delete, contentDescription = "Eliminar skill")
                }
            }
        }
    }
}

@Composable
private fun CreateSkillDialog(
    error: String?,
    onDismiss: () -> Unit,
    onCreate: (String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    IdeAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Skill Creator") },
        text = {
            Column(
                Modifier.fillMaxWidth().height(420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Cria uma pasta com SKILL.md. O agente só carrega o conteúdo quando a tarefa corresponder à descrição.", style = MaterialTheme.typography.bodySmall)
                IdeTextField(
                    value = name,
                    onValueChange = { name = it.lowercase().replace(' ', '-') },
                    label = { Text("Nome (ex.: analisar-layout)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                IdeTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Descrição / quando ativar") },
                    modifier = Modifier.fillMaxWidth(),
                )
                IdeTextField(
                    value = instructions,
                    onValueChange = { instructions = it },
                    label = { Text("Instruções da skill") },
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            DialogConfirmButton(onClick = { onCreate(name, description, instructions) }) { Text("Guardar") }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
