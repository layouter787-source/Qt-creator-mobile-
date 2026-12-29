package com.amatchstudio.code.ide

import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.amatchstudio.code.i18n.Text
import com.amatchstudio.code.i18n.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import com.amatchstudio.code.ai.AiProvidersScreen
import com.amatchstudio.code.ai.AiViewModel
import com.amatchstudio.code.preview.PreviewActivity
import com.amatchstudio.code.ndk.NdkImportScreen
import com.amatchstudio.code.ndk.NdkImportViewModel
import com.amatchstudio.code.toolchain.ToolchainManagerScreen
import com.amatchstudio.code.toolchain.ToolchainSetupBanner
import com.amatchstudio.code.toolchain.ToolchainViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

fun installApk(context: Context, apk: File) {
    if (!apk.isFile || !apk.canRead() || apk.length() == 0L) {
        Toast.makeText(context, tr("O APK não existe, está vazio ou não pode ser lido."), Toast.LENGTH_LONG).show()
        return
    }

    val packageManager = context.packageManager
    val archive = try {
        if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageArchiveInfo(
                apk.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_ACTIVITIES)
        }
    } catch (error: Exception) {
        null
    }
    if (archive == null) {
        Toast.makeText(context, tr("O PackageManager não consegue ler este APK. O pacote não será enviado para instalação."), Toast.LENGTH_LONG).show()
        return
    }
    val minSdk = archive.applicationInfo?.minSdkVersion ?: 1
    if (Build.VERSION.SDK_INT < minSdk) {
        Toast.makeText(context, tr("Este APK exige Android API $minSdk; este aparelho usa API ${Build.VERSION.SDK_INT}."), Toast.LENGTH_LONG).show()
        return
    }

    if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, tr("Permite a instalação de aplicações a partir do AMATCH STUDIO CODE e tenta novamente."), Toast.LENGTH_LONG).show()
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            Toast.makeText(context, tr("Não foi possível abrir as permissões de instalação: ${it.message}"), Toast.LENGTH_LONG).show()
        }
        return
    }

    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        val installer = packageManager.packageInstaller
        var sessionId: Int? = null
        try {
            val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(archive.packageName)
                setSize(apk.length())
            }
            val createdSessionId = installer.createSession(parameters)
            sessionId = createdSessionId
            installer.openSession(createdSessionId).use { session ->
                session.openWrite("base.apk", 0L, apk.length()).use { output ->
                    apk.inputStream().buffered().use { input -> input.copyTo(output) }
                    session.fsync(output)
                }

                val statusIntent = Intent(context, ApkInstallStatusReceiver::class.java).apply {
                    action = "${context.packageName}.APK_INSTALL_STATUS"
                }
                val mutableFlag = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val statusPendingIntent = PendingIntent.getBroadcast(
                    context,
                    createdSessionId,
                    statusIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag,
                )
                session.commit(statusPendingIntent.intentSender)
            }
        } catch (error: Exception) {
            sessionId?.let { id -> runCatching { installer.abandonSession(id) } }
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    "Não foi possível iniciar a instalação: ${error.message ?: error.javaClass.simpleName}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

/** Partilha um APK ou um AAB. */
fun shareBuild(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = if (apk.extension == "aab") "application/octet-stream" else "application/vnd.android.package-archive"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, tr("Partilhar")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val maxClipboardChars = 220_000
    val copiedText = if (text.length <= maxClipboardChars) {
        text
    } else {
        var start = text.length - maxClipboardChars
        if (start < text.length && text[start].isLowSurrogate() && start > 0 && text[start - 1].isHighSurrogate()) start++
        "[Trecho final copiado; ${text.length - start} de ${text.length} caracteres]\n" + text.substring(start)
    }
    try {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, copiedText))
        val message = if (text.length <= maxClipboardChars) "Copiado" else "Trecho final copiado para evitar erro do clipboard"
        Toast.makeText(context, tr(message), Toast.LENGTH_LONG.takeIf { text.length > maxClipboardChars } ?: Toast.LENGTH_SHORT).show()
    } catch (_: RuntimeException) {
        Toast.makeText(context, tr("Não foi possível copiar este conteúdo. Tente um trecho menor."), Toast.LENGTH_LONG).show()
    }
}

/** Raiz da IDE: Home -> Workspace, com Configuracoes (hub e subtelas) por cima. */
@Composable
fun IdeApp(
    viewModel: IdeViewModel,
    toolchainViewModel: ToolchainViewModel,
    ndkImportViewModel: NdkImportViewModel,
    restoreLast: Boolean = true,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editorSettings by viewModel.settings.editor.collectAsStateWithLifecycle()
    val appearance by viewModel.settings.appearance.collectAsStateWithLifecycle()
    val keystoreViewModel: KeystoreViewModel = viewModel()
    val aiViewModel: AiViewModel = viewModel()
    val cppState by toolchainViewModel.state(com.amatchstudio.code.projectmodel.Language.CPP).collectAsStateWithLifecycle()
    val aiState by aiViewModel.state.collectAsStateWithLifecycle()
    // Rota de configuracoes: null = fechado; "hub" = menu; demais = subtelas.
    var route by remember { mutableStateOf<String?>(null) }
    var homeTab by remember { mutableStateOf("projects") }
    val context = LocalContext.current
    val projectsRoot = remember(context) {
        File(context.filesDir, "projects").apply { mkdirs() }
    }

    LaunchedEffect(Unit) {
        val store = KeystoreStore(context)
        viewModel.signingProvider = { project -> store.specFor(project) }
    }

    LaunchedEffect(state.notice) {
        state.notice?.let {
            Toast.makeText(context, tr(it), Toast.LENGTH_LONG).show()
            viewModel.dismissNotice()
        }
    }

    // Instalacao automatica depois de um build "Executar" bem-sucedido.
    LaunchedEffect(state.build) {
        val build = state.build
        if (build is BuildPanelState.Done && build.autoInstall && build.outcome.apk != null) {
            viewModel.consumeInstall()
            installApk(context, build.outcome.apk)
        }
    }

    // A prévia corre noutro processo; se a app falhar lá, o erro mostra-se aqui.
    var previewCrash by remember { mutableStateOf<String?>(null) }
    val openPreview = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        val file = PreviewActivity.crashFile(context)
        previewCrash = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()
        file.delete()
    }
    LaunchedEffect(state.previewApk) {
        state.previewApk?.let { apk ->
            viewModel.consumePreview()
            PreviewActivity.crashFile(context).delete()
            openPreview.launch(PreviewActivity.intent(context, apk))
        }
    }
    previewCrash?.let { report ->
        IdeAlertDialog(
            onDismissRequest = { previewCrash = null },
            title = { Text("A tua app falhou na prévia") },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    com.amatchstudio.code.i18n.RawText(
                        report.take(4_000), Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        style = MaterialTheme.typography.labelSmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    )
                }
            },
            dismissButton = { DialogDismissButton(onClick = { previewCrash = null }) { Text("Fechar") } },
            confirmButton = { DialogConfirmButton(onClick = { copyToClipboard(context, "falha", report); previewCrash = null }) { Text("Copiar") } },
        )
    }
    state.imagePreview?.let { com.amatchstudio.code.preview.ImagePreviewDialog(it, viewModel::closeImage) }

    val current = route
    when {
        current != null -> {
            val back: () -> Unit = { route = when (current) { "hub" -> null; "ndk" -> "toolchains"; else -> "hub" } }
            BackHandler(onBack = back)
            when (current) {
                "appearance" -> AppearanceScreen(appearance, viewModel.settings::updateAppearance, back, editorSettings.syntaxThemeId, { id -> viewModel.settings.update { it.copy(syntaxThemeId = id) } })
                "editor" -> EditorSettingsScreen(editorSettings, appearance, viewModel.settings::update, back)
                "keystore" -> KeystoreScreen(keystoreViewModel, back)
                "toolchains" -> ToolchainManagerScreen(toolchainViewModel, back, onImportNdk = { route = "ndk" })
                "ndk" -> {
                    val ndk by ndkImportViewModel.state.collectAsStateWithLifecycle()
                    NdkImportScreen(
                        state = ndk,
                        onSearch = ndkImportViewModel::searchDownloads,
                        onStoragePermissionResult = ndkImportViewModel::onStoragePermissionResult,
                        onPickedUri = ndkImportViewModel::importUri,
                        onUseCandidate = ndkImportViewModel::importCandidate,
                        onCancel = ndkImportViewModel::cancelImport,
                        onDismissSuccess = { ndkImportViewModel.dismissSuccess(); back() },
                        onBack = back,
                    )
                }
                "devtools" -> DeveloperToolsScreen(
                    project = state.project,
                    logcatEntries = state.logcatEntries,
                    logcatStatus = state.logcatStatus,
                    logcatRunning = state.logcatRunning,
                    onStartLogcat = viewModel::startLogcat,
                    onStopLogcat = viewModel::stopLogcat,
                    onClearLogcat = viewModel::clearLogcat,
                    onOpenSdkManager = { route = "toolchains" },
                    onOpenGitHub = { route = "github" },
                    onFilesChanged = viewModel::reloadAllFromDisk,
                    onBack = back,
                )
                "language" -> com.amatchstudio.code.i18n.LanguageScreen(back)
                "github" -> GitHubScreen(onOpenProject = { route = null; viewModel.openProject(it) }, onBack = back)
                "ai" -> AiProvidersScreen(aiState, aiViewModel, back)
                "logs" -> LogsScreen(viewModel.fullBuildLog(), back)
                "about" -> AboutScreen(back)
                else -> SettingsHub(onNavigate = { route = it }, onBack = { route = null })
            }
        }
        state.project != null -> {
            BackHandler { viewModel.closeProject() }
            IdeWorkspace(viewModel = viewModel, state = state, settings = editorSettings.resolved(appearance), onSettings = { route = "hub" }, onOpenGitHub = { route = "github" }, onOpenKeys = { route = "keystore" })
        }
        homeTab == "terminal" -> GlobalTerminalScreen(
            projectsRoot = projectsRoot,
            onProjects = {
                homeTab = "projects"
                viewModel.refreshProjects()
            },
            onSettings = { route = "hub" },
            onWorkspaceChanged = viewModel::refreshProjects,
            onOpenProject = { directory ->
                val manifest = com.amatchstudio.code.projectmodel.ProjectModelLoader.fileFor(directory)
                if (manifest.isFile) viewModel.openProject(directory)
                else Toast.makeText(context, tr("Esta pasta não contém um projeto AMATCH STUDIO CODE válido."), Toast.LENGTH_LONG).show()
            },
        )
        else -> IdeHomeScreen(
            state = state,
            onOpen = { viewModel.openProject(it.dir) },
            onDelete = viewModel::deleteProject,
            onCreate = viewModel::createProject,
            suggestPackage = viewModel::suggestPackage,
            onSettings = { route = "hub" },
            onTerminal = {
                homeTab = "terminal"
                viewModel.refreshProjects()
            },
            onRefresh = viewModel::refreshProjects,
            notice = { modifier ->
                ToolchainSetupBanner(cppState, toolchainViewModel::startCppSetup, toolchainViewModel::toggleManualPause, modifier)
            },
        )
    }
}
