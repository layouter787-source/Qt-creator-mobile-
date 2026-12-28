package com.amatchstudio.code.ide

import android.content.Context
import com.amatchstudio.code.buildengine.DownloadProgressListener
import com.amatchstudio.code.buildengine.TermuxToolchainInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Um pacote do Termux que a app instala quando é preciso, uma única vez, mesmo que dois ecrãs o peçam ao mesmo tempo.
 *
 * @param alias nome da ligação que substitui o prefixo do Termux dentro dos binários; não pode ter mais de três letras.
 */
open class ToolPackage(private val name: String, private val alias: String, private val directory: String, private val program: String) {
    private val lock = Mutex()
    private val _progress = MutableStateFlow<Float?>(null)

    /** 0..1 durante a instalação; null fora dela. */
    val progress: StateFlow<Float?> = _progress.asStateFlow()

    fun executable(context: Context): File = File(context.applicationContext.filesDir, "$directory/usr/bin/$program")
    /** O instalador deixa `.patch-pending` enquanto a instalação não acaba: uma que ficou a meio tem de continuar. */
    fun isInstalled(context: Context): Boolean =
        executable(context).canExecute() && !File(context.applicationContext.filesDir, "$directory/.patch-pending").exists()

    suspend fun ensure(context: Context) = lock.withLock {
        if (isInstalled(context)) return@withLock
        _progress.value = 0f
        try {
            withContext(Dispatchers.IO) {
                TermuxToolchainInstaller(
                    rootPackage = name,
                    prefixAlias = "/data/data/${context.packageName}/files/$alias",
                    progressListener = DownloadProgressListener { _progress.value = it.fraction.coerceIn(0f, 1f) },
                ).install(File(context.applicationContext.filesDir, directory))
            }
            check(isInstalled(context)) { "O pacote $name ficou incompleto." }
        } finally {
            _progress.value = null
        }
    }
}

object GitInstaller : ToolPackage("git", "git", WorkspaceGitManager.INSTALL_DIRECTORY, "git")
object DebuggerInstaller : ToolPackage("lldb", "dbg", "toolchain/lldb", "lldb")
