package com.qtcreatormobile.app.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qtcreatormobile.projectmodel.BuildDependency
import com.qtcreatormobile.projectmodel.BuildDependencyKind
import com.qtcreatormobile.projectmodel.BuildDependencyScope
import com.qtcreatormobile.projectmodel.BuildModule
import com.qtcreatormobile.projectmodel.BuildModuleType
import com.qtcreatormobile.projectmodel.BuildWorkspace
import com.qtcreatormobile.projectmodel.BuildWorkspaceEditor
import com.qtcreatormobile.projectmodel.BuildWorkspaceLoader
import com.qtcreatormobile.projectmodel.ProjectModelLoader
import java.io.File

private data class ModuleDraft(
    val id: String,
    val path: String,
    val type: BuildModuleType,
    val namespace: String,
    val minSdk: String,
)

@Composable
internal fun BuildModulesDialog(
    project: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val loaded = remember(project) {
        runCatching {
            val manifest = File(project, BuildWorkspaceLoader.FILE_NAME)
            if (manifest.isFile) {
                BuildWorkspaceLoader.loadFromFile(manifest)
            } else {
                val model = ProjectModelLoader.loadFromFile(File(project, "qtcm.project.yaml"))
                val target = model.targets.first()
                BuildWorkspace(
                    schemaVersion = BuildWorkspace.CURRENT_SCHEMA_VERSION,
                    name = model.name,
                    modules = listOf(
                        BuildModule(
                            id = target.id,
                            path = ".",
                            type = BuildModuleType.ANDROID_APP,
                            namespace = model.packageName,
                            minSdk = target.minSdk,
                        ),
                    ),
                ).also { it.validate() }
            }
        }
    }
    var workspace by remember(project) { mutableStateOf(loaded.getOrNull()) }
    var selectedModuleId by remember(project) { mutableStateOf(loaded.getOrNull()?.modules?.firstOrNull()?.id) }
    var moduleDraft by remember { mutableStateOf<ModuleDraft?>(null) }
    var dependencyKind by remember { mutableStateOf(BuildDependencyKind.MAVEN) }
    var dependencyScope by remember { mutableStateOf(BuildDependencyScope.IMPLEMENTATION) }
    var dependencyNotation by remember { mutableStateOf("") }
    var dependencyMenu by remember { mutableStateOf(false) }
    var scopeMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(loaded.exceptionOrNull()?.message) }
    var saving by remember { mutableStateOf(false) }

    val current = workspace
    val selected = current?.modules?.firstOrNull { it.id == selectedModuleId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Módulos e dependências") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (current == null) {
                    Text(
                        error ?: "Não foi possível abrir a configuração de módulos.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(
                        current.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "MÓDULOS  ·  ${current.modules.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    current.modules.forEach { module ->
                        val active = module.id == selectedModuleId
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable { selectedModuleId = module.id },
                            color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Text(
                                    module.id,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    "${module.type.yamlValue}  ·  ${module.path}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            moduleDraft = ModuleDraft("", "", BuildModuleType.JAVA_LIBRARY, "", "")
                        }) { Text("Adicionar módulo") }
                        TextButton(
                            enabled = selected != null,
                            onClick = {
                                selected?.let {
                                    moduleDraft = ModuleDraft(
                                        it.id, it.path, it.type, it.namespace.orEmpty(), it.minSdk?.toString().orEmpty(),
                                    )
                                }
                            },
                        ) { Text("Editar") }
                        TextButton(
                            enabled = selected != null && current.modules.size > 1,
                            onClick = {
                                val module = selected ?: return@TextButton
                                val referencedBy = current.modules.filter { candidate ->
                                    candidate.dependencies.any {
                                        it.kind == BuildDependencyKind.PROJECT && it.notation == module.id
                                    }
                                }
                                if (referencedBy.isNotEmpty()) {
                                    error = "Não é possível remover '${module.id}': usado por ${referencedBy.joinToString { it.id }}."
                                } else {
                                    val remaining = current.modules - module
                                    val updated = current.copy(modules = remaining)
                                    runCatching { updated.validate() }.onSuccess {
                                        workspace = updated
                                        selectedModuleId = remaining.firstOrNull()?.id
                                        error = null
                                    }.onFailure { error = it.message }
                                }
                            },
                        ) { Text("Remover") }
                    }

                    Spacer(Modifier.height(2.dp))
                    Text(
                        "DEPENDÊNCIAS  ·  ${selected?.dependencies?.size ?: 0}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (selected == null) {
                        Text("Seleciona um módulo para gerir as dependências.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        selected.dependencies.forEachIndexed { index, dependency ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f), RoundedCornerShape(8.dp))
                                    .padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(dependency.notation, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${dependency.kind.name.lowercase()} · ${dependency.scope.yamlValue}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = {
                                    workspace = current.copy(
                                        modules = current.modules.map { module ->
                                            if (module.id == selected.id) module.copy(
                                                dependencies = module.dependencies.filterIndexed { i, _ -> i != index },
                                            ) else module
                                        },
                                    )
                                    error = null
                                }) { Text("Remover") }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Column(Modifier.weight(1f)) {
                                TextButton(onClick = { dependencyMenu = true }) {
                                    Text(dependencyKind.name.lowercase())
                                }
                                DropdownMenu(expanded = dependencyMenu, onDismissRequest = { dependencyMenu = false }) {
                                    BuildDependencyKind.entries.forEach { kind ->
                                        DropdownMenuItem(
                                            text = { Text(kind.name.lowercase()) },
                                            onClick = { dependencyKind = kind; dependencyMenu = false },
                                        )
                                    }
                                }
                            }
                            Column {
                                TextButton(onClick = { scopeMenu = true }) { Text(dependencyScope.yamlValue) }
                                DropdownMenu(expanded = scopeMenu, onDismissRequest = { scopeMenu = false }) {
                                    BuildDependencyScope.entries.forEach { scope ->
                                        DropdownMenuItem(
                                            text = { Text(scope.yamlValue) },
                                            onClick = { dependencyScope = scope; scopeMenu = false },
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = dependencyNotation,
                            onValueChange = { dependencyNotation = it; error = null },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = {
                                Text(
                                    when (dependencyKind) {
                                        BuildDependencyKind.PROJECT -> "ID do módulo (ex.: core)"
                                        BuildDependencyKind.MAVEN -> "group:artifact:version"
                                        BuildDependencyKind.FILE -> "Caminho relativo (ex.: libs/local.jar)"
                                    },
                                )
                            },
                        )
                        TextButton(onClick = {
                            val notation = dependencyNotation.trim()
                            val dependency = BuildDependency(dependencyKind, notation, dependencyScope)
                            val updated = current.copy(
                                modules = current.modules.map { module ->
                                    if (module.id == selected.id) module.copy(dependencies = module.dependencies + dependency)
                                    else module
                                },
                            )
                            runCatching { updated.validate() }.onSuccess {
                                val duplicate = selected.dependencies.any {
                                    it.kind == dependency.kind && it.notation == dependency.notation && it.scope == dependency.scope
                                }
                                if (duplicate) error = "Esta dependência já existe."
                                else {
                                    workspace = updated
                                    dependencyNotation = ""
                                    error = null
                                }
                            }.onFailure { error = it.message }
                        }) { Text("Adicionar dependência") }
                    }

                    Text(
                        "A estrutura de módulos é guardada em qtcm.build.yaml e usada pelo QBuild. O build suporta dependências de projeto, Maven com versão fixa, JAR/AAR locais, módulos Android/Java e empacotamento de manifesto, recursos e assets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = current != null && !saving,
                onClick = {
                    val toSave = current ?: return@Button
                    saving = true
                    val result = runCatching {
                        val root = project.canonicalFile
                        toSave.modules.forEach { module ->
                            val directory = File(root, module.path).canonicalFile
                            require(directory.toPath().startsWith(root.toPath())) {
                                "O caminho do módulo '${module.id}' sai do projeto."
                            }
                            if (!directory.exists()) require(directory.mkdirs()) {
                                "Não foi possível criar a pasta do módulo '${module.id}'."
                            }
                            require(directory.isDirectory) {
                                "A pasta do módulo '${module.id}' não é um diretório."
                            }
                            if (module.path != ".") {
                                val sourceRelatives = when (module.type) {
                                    BuildModuleType.NATIVE_LIBRARY -> listOf("src/main/cpp")
                                    BuildModuleType.ANDROID_APP, BuildModuleType.ANDROID_LIBRARY,
                                    BuildModuleType.JAVA_LIBRARY -> listOf("src/main/java", "src/main/kotlin")
                                }
                                sourceRelatives.forEach { relative ->
                                    val source = File(directory, relative)
                                    require(source.canonicalFile.toPath().startsWith(root.toPath())) {
                                        "A source root de '${module.id}' sai da pasta do projeto."
                                    }
                                    if (!source.exists()) require(source.mkdirs()) {
                                        "Não foi possível criar a source root de '${module.id}'."
                                    } else require(source.isDirectory) {
                                        "A source root de '${module.id}' não é um diretório."
                                    }
                                }
                            }
                        }
                        BuildWorkspaceEditor.save(root, toSave)
                    }
                    saving = false
                    result.onSuccess {
                        onSaved()
                        onDismiss()
                    }.onFailure {
                        error = it.message ?: "Não foi possível guardar os módulos."
                    }
                },
            ) { Text(if (saving) "A guardar…" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )

    moduleDraft?.let { draft ->
        ModuleEditorDialog(
            initial = draft,
            onDismiss = { moduleDraft = null },
            onSave = { updatedModule ->
                val base = workspace ?: return@ModuleEditorDialog "Configuração indisponível."
                val replaced = if (base.modules.any { it.id == draft.id }) {
                    base.modules.map { if (it.id == draft.id) updatedModule else it }
                } else {
                    base.modules + updatedModule
                }
                val idAdjusted = if (draft.id.isNotBlank() && draft.id != updatedModule.id) {
                    replaced.map { module ->
                        module.copy(
                            dependencies = module.dependencies.map { dependency ->
                                if (dependency.kind == BuildDependencyKind.PROJECT && dependency.notation == draft.id) {
                                    dependency.copy(notation = updatedModule.id)
                                } else dependency
                            },
                        )
                    }
                } else replaced
                val candidate = base.copy(modules = idAdjusted)
                runCatching { candidate.validate() }.fold(
                    onSuccess = {
                        workspace = candidate
                        selectedModuleId = updatedModule.id
                        moduleDraft = null
                        error = null
                        null
                    },
                    onFailure = { it.message ?: "Dados inválidos." },
                )
            },
        )
    }
}

@Composable
private fun ModuleEditorDialog(
    initial: ModuleDraft,
    onDismiss: () -> Unit,
    onSave: (BuildModule) -> String?,
) {
    var id by remember(initial) { mutableStateOf(initial.id) }
    var path by remember(initial) { mutableStateOf(initial.path) }
    var type by remember(initial) { mutableStateOf(initial.type) }
    var namespace by remember(initial) { mutableStateOf(initial.namespace) }
    var minSdk by remember(initial) { mutableStateOf(initial.minSdk) }
    var typeMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Novo módulo" else "Editar módulo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(id, { id = it; error = null }, label = { Text("ID") }, singleLine = true)
                OutlinedTextField(path, { path = it; error = null }, label = { Text("Pasta relativa") }, singleLine = true)
                TextButton(onClick = { typeMenu = true }) { Text("Tipo: ${type.yamlValue}") }
                DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                    BuildModuleType.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.yamlValue) },
                            onClick = { type = option; typeMenu = false },
                        )
                    }
                }
                if (type.isAndroid) {
                    OutlinedTextField(namespace, { namespace = it; error = null }, label = { Text("Namespace") }, singleLine = true)
                    OutlinedTextField(minSdk, { minSdk = it; error = null }, label = { Text("minSdk") }, singleLine = true)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val sdk = minSdk.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                val module = BuildModule(
                    id = id.trim(),
                    path = path.trim().replace('\\', '/'),
                    type = type,
                    namespace = namespace.trim().takeIf { it.isNotEmpty() },
                    minSdk = if (type.isAndroid) sdk else null,
                )
                val message = when {
                    minSdk.isNotBlank() && sdk == null -> "minSdk precisa de ser um número."
                    else -> onSave(module)
                }
                if (message != null) error = message
            }) { Text("Guardar módulo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
