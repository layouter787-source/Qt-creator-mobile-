package com.amatchstudio.code.toolchain

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amatchstudio.code.buildengine.Aapt2TermuxInstaller
import com.amatchstudio.code.buildengine.BundledKotlin
import com.amatchstudio.code.buildengine.BundledKotlinInstaller
import com.amatchstudio.code.buildengine.CachingToolchainProvisioner
import com.amatchstudio.code.buildengine.DownloadControl
import com.amatchstudio.code.buildengine.DownloadPausedException
import com.amatchstudio.code.buildengine.DownloadProgressListener
import com.amatchstudio.code.buildengine.HttpDownloader
import com.amatchstudio.code.buildengine.JdkInstaller
import com.amatchstudio.code.buildengine.ManifestSpec
import com.amatchstudio.code.buildengine.NativeSysroot
import com.amatchstudio.code.buildengine.NdkRuntimeLibrariesInstaller
import com.amatchstudio.code.buildengine.PackagingLayout
import com.amatchstudio.code.buildengine.PackagingToolsInstaller
import com.amatchstudio.code.buildengine.TermuxToolchainInstaller
import com.amatchstudio.code.buildengine.ToolchainInstaller
import com.amatchstudio.code.buildengine.ToolchainLayout
import com.amatchstudio.code.buildengine.ToolchainStage
import com.amatchstudio.code.buildengine.ToolchainStageListener
import com.amatchstudio.code.projectmodel.Language
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class ToolchainViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        const val PAUSED_BY_USER = "Em pausa"
    }

    private val toolchainRoot = File(application.filesDir, "toolchain")
    private val packagingDir = File(toolchainRoot, PackagingLayout.SUBDIR)
    private val kotlinAssets = AndroidAssetSource(application.assets)
    private val downloadControl = DownloadControl()
    private val downloader = HttpDownloader(downloadControl)
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private val pausePreferences = application.getSharedPreferences("toolchain-downloads", Application.MODE_PRIVATE)
    private val autoPauseReasons = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var manuallyPaused = pausePreferences.getBoolean("manual_pause", false)
    @Volatile private var activeLanguage: Language? = null
    @Volatile private var activeJob: kotlinx.coroutines.Job? = null
    private var kotlinJob: kotlinx.coroutines.Job? = null
    private val setupRunning = AtomicBoolean(false)

    private val lastFractions = ConcurrentHashMap<Language, Float>().apply {
        put(Language.CPP, 0f)
    }

    private val states: Map<Language, MutableStateFlow<ToolchainUiState>> =
        listOf(Language.CPP, Language.KOTLIN).associateWith { language ->
            MutableStateFlow<ToolchainUiState>(if (isFullyInstalled(language)) ToolchainUiState.Installed else ToolchainUiState.NotInstalled)
        }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { refreshNetworkPause() }
        override fun onLost(network: Network) { refreshNetworkPause() }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { refreshNetworkPause() }
    }

    /** O utilizador (ou o Wi-Fi) já autorizou a transferência nesta sessão. */
    @Volatile private var requested = false

    init {
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        runCatching { connectivity.registerNetworkCallback(request, networkCallback) }
        refreshNetworkPause()
        prepareKotlin()
    }

    fun state(language: Language): StateFlow<ToolchainUiState> =
        states.getValue(if (language == Language.C) Language.CPP else language).asStateFlow()

    fun isInstalled(language: Language): Boolean = isFullyInstalled(language)

    private fun isFullyInstalled(language: Language): Boolean {
        if (!mainBinaryFile(language).isFile) return false
        return when (language) {
            Language.CPP, Language.C -> isPackagingInstalled() && isJdkInstalled() && isNdkRuntimeInstalled() && isSysrootInstalled()
            Language.KOTLIN -> BundledKotlin.isInstalled(kotlinAssets, installRootDir(Language.KOTLIN))
            Language.JAVA -> isJdkInstalled()
        }
    }

    private fun isPackagingInstalled(): Boolean =
        File(packagingDir, PackagingLayout.AAPT2_BINARY).isFile &&
            File(packagingDir, PackagingLayout.D8_JAR).isFile &&
            File(packagingDir, PackagingLayout.APKSIGNER_JAR).isFile &&
            PackagingToolsInstaller.isCurrent(packagingDir)

    private fun isJdkInstalled(): Boolean {
        val root = installRootDir(Language.JAVA)
        return File(root, PackagingLayout.JAVA_BINARY).isFile &&
            File(root, PackagingLayout.JAVAC_BINARY).isFile &&
            File(root, PackagingLayout.KEYTOOL_BINARY).isFile &&
            File(root, PackagingLayout.JVM_LIBRARY).isFile
    }

    private fun isSysrootInstalled(): Boolean = installRootDir(Language.CPP).let {
        NativeSysroot.isUsable(NativeSysroot.resolve(it)) && File(it, NativeSysroot.GRAPHICS_HEADER).isFile
    }

    private fun isNdkRuntimeInstalled(): Boolean {
        val libDir = File(installRootDir(Language.CPP), "usr/lib")
        return NdkRuntimeLibrariesInstaller.REQUIRED_LIBRARIES.all { File(libDir, it).let { lib -> lib.isFile && lib.length() > 0L } }
    }

    private fun installRootDir(language: Language): File = File(toolchainRoot, ToolchainLayout.subdirFor(language))
    private fun mainBinaryFile(language: Language): File = File(installRootDir(language), ToolchainLayout.mainBinaryNameFor(language))

    fun startCppSetup() {
        requested = true
        if (states.getValue(Language.CPP).value is ToolchainUiState.Downloading || activeJob?.isActive == true) return
        launchSetup(Language.CPP) { stateFlow, progress, stages ->
            val prefixAlias = "/data/data/${getApplication<Application>().packageName}/files/usr"
            runStep(mainBinaryFile(Language.CPP), installRootDir(Language.CPP), stateFlow, stages, "clang", "packages.termux.dev (termux-main, aarch64)") {
                TermuxToolchainInstaller(downloader = downloader, prefixAlias = prefixAlias, progressListener = progress, stageListener = stages)
            }
            val runtimeMarker = File(installRootDir(Language.CPP), "usr/lib/${NdkRuntimeLibrariesInstaller.READY_MARKER}")
            if (!isNdkRuntimeInstalled()) runtimeMarker.delete()
            runStep(
                runtimeMarker, installRootDir(Language.CPP), stateFlow, stages, "ndk-runtime",
                "packages.termux.dev (pacote ndk-sysroot)",
                extraRequiredFiles = NdkRuntimeLibrariesInstaller.REQUIRED_LIBRARIES.map { "usr/lib/$it" },
            ) {
                NdkRuntimeLibrariesInstaller(
                    TermuxToolchainInstaller(
                        rootPackage = "ndk-sysroot", downloader = downloader, prefixAlias = prefixAlias,
                        progressListener = progress, stageListener = stages,
                    )
                )
            }
            runStep(
                File(installRootDir(Language.CPP), NativeSysroot.GRAPHICS_HEADER), installRootDir(Language.CPP), stateFlow, stages,
                "gles-headers", "packages.termux.dev (pacote ${NativeSysroot.GRAPHICS_HEADERS_PACKAGE})",
            ) {
                TermuxToolchainInstaller(
                    rootPackage = NativeSysroot.GRAPHICS_HEADERS_PACKAGE, downloader = downloader, prefixAlias = prefixAlias,
                    progressListener = progress, stageListener = stages,
                )
            }
            val jdkPrefixAlias = "/data/data/${getApplication<Application>().packageName}/files/jdk"
            runStep(
                mainBinaryFile(Language.JAVA), installRootDir(Language.JAVA), stateFlow, stages,
                "jdk-termux-openjdk-25", "packages.termux.dev (openjdk-25, aarch64)",
                version = PackagingLayout.OPENJDK_VERSION,
                extraRequiredFiles = listOf(
                    PackagingLayout.JAVAC_BINARY,
                    PackagingLayout.KEYTOOL_BINARY,
                    PackagingLayout.JVM_LIBRARY,
                ),
            ) {
                JdkInstaller(
                    prefixAlias = jdkPrefixAlias,
                    downloader = downloader,
                    progressListener = progress,
                    stageListener = stages,
                )
            }
            runStep(File(packagingDir, PackagingLayout.AAPT2_BINARY), packagingDir, stateFlow, stages, "aapt2", "packages.termux.dev (pacote aapt2)") {
                Aapt2TermuxInstaller(
                    termuxRoot = installRootDir(Language.CPP),
                    termuxInstaller = TermuxToolchainInstaller(
                        rootPackage = "aapt2", downloader = downloader, prefixAlias = prefixAlias,
                        progressListener = progress, stageListener = stages,
                    ),
                )
            }
            runStep(
                File(packagingDir, PackagingLayout.ANDROID_JAR), packagingDir, stateFlow, stages,
                PackagingToolsInstaller.TOOL_ID, "dl.google.com/android/repository (repository2-3.xml)", version = PackagingToolsInstaller.VERSION,
            ) {
                PackagingToolsInstaller(downloader = downloader, progressListener = progress, stageListener = stages)
            }
        }
    }

    /**
     * Desempacota o Kotlin que vem no APK. Não usa rede, por isso não depende da instalação do ambiente
     * nativo, da pausa nem do serviço de transferências.
     */
    fun prepareKotlin() {
        val state = states.getValue(Language.KOTLIN)
        if (state.value is ToolchainUiState.Installed || kotlinJob?.isActive == true) return
        state.value = ToolchainUiState.Extracting
        kotlinJob = viewModelScope.launch(Dispatchers.IO) {
            state.value = try {
                val root = installRootDir(Language.KOTLIN)
                // Resto de outra versão da app ou de uma preparação interrompida.
                root.deleteRecursively()
                BundledKotlinInstaller(kotlinAssets, DownloadProgressListener { }, ToolchainStageListener { }).install(root)
                check(isFullyInstalled(Language.KOTLIN)) { "O Kotlin incluído ficou incompleto." }
                ToolchainUiState.Installed
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                ToolchainUiState.Failed(e.message ?: "Não foi possível preparar o Kotlin incluído.")
            }
        }
    }

    fun toggleManualPause() {
        manuallyPaused = !manuallyPaused
        pausePreferences.edit().putBoolean("manual_pause", manuallyPaused).apply()
        syncPauseState()
        if (!isPaused() && activeJob?.isActive != true) resumeSetup()
    }

    fun pauseForBackground() {
        autoPauseReasons += "background"
        syncPauseState()
    }

    fun resumeFromBackground() {
        autoPauseReasons -= "background"
        syncPauseState()
        if (!isPaused() && activeJob?.isActive != true) resumeSetup()
    }

    private fun refreshNetworkPause() {
        val network = connectivity.activeNetwork
        val capabilities = network?.let(connectivity::getNetworkCapabilities)
        val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        if (hasInternet) autoPauseReasons -= "network" else autoPauseReasons += "network"
        syncPauseState()
        if (hasInternet && !isPaused() && activeJob?.isActive != true && (requested || !isMetered())) resumeSetup()
    }

    private fun isPaused() = manuallyPaused || autoPauseReasons.isNotEmpty()

    private fun syncPauseState() {
        if (isPaused()) {
            downloadControl.pause()
            activeLanguage?.let { language ->
                val message = pauseMessage()
                states.getValue(language).value = ToolchainUiState.Paused(lastFractions[language] ?: 0f, message)
                ToolchainDownloadService.paused(getApplication(), message)
            }
        } else {
            downloadControl.resume()
        }
    }

    private fun pauseMessage(): String = when {
        manuallyPaused -> PAUSED_BY_USER
        "network" in autoPauseReasons -> "Aguardando conexão com a internet"
        else -> "Pausado enquanto o app está em segundo plano"
    }

    private fun launchSetup(language: Language, work: suspend (MutableStateFlow<ToolchainUiState>, DownloadProgressListener, ToolchainStageListener) -> Unit) {
        if (!setupRunning.compareAndSet(false, true)) return
        val stateFlow = states.getValue(language)
        val progress: DownloadProgressListener
        val stages: ToolchainStageListener
        try {
            activeLanguage = language
            lastFractions[language] = (stateFlow.value as? ToolchainUiState.Paused)?.fraction ?: lastFractions[language] ?: 0f
            progress = progressListenerFor(language, stateFlow)
            stages = intermediateStageListenerFor(language, stateFlow)
            ToolchainDownloadService.start(getApplication())
        } catch (e: Throwable) {
            activeLanguage = null
            setupRunning.set(false)
            throw e
        }
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    if (isPaused()) {
                        stateFlow.value = ToolchainUiState.Paused(lastFractions[language] ?: 0f, pauseMessage())
                        delay(400)
                        continue
                    }
                    try {
                        stateFlow.value = ToolchainUiState.Downloading(lastFractions[language] ?: 0f)
                        work(stateFlow, progress, stages)
                        while (isPaused()) {
                            stateFlow.value = ToolchainUiState.Paused(lastFractions[language] ?: 0f, pauseMessage())
                            delay(400)
                        }
                        stateFlow.value = ToolchainUiState.Installed
                        lastFractions[language] = 1f
                        ToolchainDownloadService.finish(getApplication(), success = true)
                        break
                    } catch (_: DownloadPausedException) {
                        // O .part fica no disco; o loop retoma na proxima tentativa.
                    } catch (e: IOException) {
                        if (isPaused()) {
                            // Desconectar a requisicao ao pausar pode gerar IOException.
                        } else if (!hasInternet()) {
                            autoPauseReasons += "network"
                            syncPauseState()
                        } else throw e
                    }
                }
            } catch (e: Exception) {
                val message = e.message ?: "Falha desconhecida ao preparar o ambiente."
                stateFlow.value = ToolchainUiState.Failed(message)
                ToolchainDownloadService.finish(getApplication(), success = false, message = message)
            } finally {
                activeJob = null
                activeLanguage = null
                setupRunning.set(false)
            }
        }
    }

    private fun resumeSetup() {
        if (states.getValue(Language.CPP).value !is ToolchainUiState.Installed) startCppSetup()
    }

    private fun hasInternet(): Boolean {
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        // Sem exigir VALIDATED: essa prova depende de servidores da Google, bloqueados em algumas redes.
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isMetered(): Boolean = connectivity.isActiveNetworkMetered

    /** No arranque: em Wi-Fi instala sozinho; em dados móveis espera que o utilizador peça. */
    fun startCppSetupIfFree() { if (!isMetered()) startCppSetup() }

    private fun runStep(
        expectedFile: File,
        installRoot: File,
        stateFlow: MutableStateFlow<ToolchainUiState>,
        stages: ToolchainStageListener,
        toolId: String,
        source: String,
        version: String = CachingToolchainProvisioner.UNTRACKED_VERSION,
        extraRequiredFiles: List<String> = emptyList(),
        installerFactory: () -> ToolchainInstaller,
    ) {
        activeLanguage?.let { lastFractions[it] = 0f }
        stateFlow.value = ToolchainUiState.Downloading(0f)
        val relative = runCatching { expectedFile.relativeTo(installRoot).path }.getOrNull()
        val manifest = relative?.let { ManifestSpec(toolId, version, source, listOf(it) + extraRequiredFiles) }
        CachingToolchainProvisioner(expectedFile.absolutePath, installRoot, installerFactory(), stages, manifest).ensureAvailable()
    }

    private fun progressListenerFor(language: Language, stateFlow: MutableStateFlow<ToolchainUiState>) = DownloadProgressListener { progress ->
        lastFractions[language] = progress.fraction.coerceIn(0f, 1f)
        if (stateFlow.value is ToolchainUiState.Downloading) {
            stateFlow.value = ToolchainUiState.Downloading(lastFractions[language] ?: 0f)
            ToolchainDownloadService.progress(getApplication(), lastFractions[language] ?: 0f)
        }
    }

    private fun intermediateStageListenerFor(language: Language, stateFlow: MutableStateFlow<ToolchainUiState>) = ToolchainStageListener { stage ->
        when (stage) {
            ToolchainStage.DOWNLOADING -> stateFlow.value = ToolchainUiState.Downloading(lastFractions[language] ?: 0f)
            ToolchainStage.EXTRACTING -> stateFlow.value = ToolchainUiState.Extracting
            ToolchainStage.INTEGRATING -> stateFlow.value = ToolchainUiState.Integrating
            else -> Unit
        }
    }

    override fun onCleared() {
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        downloadControl.pause()
        super.onCleared()
    }
}
