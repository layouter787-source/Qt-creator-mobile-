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

/** Instala o Git uma única vez, mesmo que dois ecrãs o peçam ao mesmo tempo. */
object GitInstaller {
    private val lock = Mutex()
    private val _progress = MutableStateFlow<Float?>(null)

    /** 0..1 durante a instalação; null fora dela. */
    val progress: StateFlow<Float?> = _progress.asStateFlow()

    suspend fun ensure(context: Context) = lock.withLock {
        val files = context.applicationContext.filesDir
        if (WorkspaceGitManager(files).isAvailable()) return@withLock
        _progress.value = 0f
        try {
            withContext(Dispatchers.IO) {
                TermuxToolchainInstaller(
                    rootPackage = "git",
                    prefixAlias = "/data/data/${context.packageName}/files/git",
                    progressListener = DownloadProgressListener { _progress.value = it.fraction.coerceIn(0f, 1f) },
                ).install(File(files, WorkspaceGitManager.INSTALL_DIRECTORY))
            }
            check(WorkspaceGitManager(files).isAvailable()) { "O pacote do Git ficou incompleto." }
        } finally {
            _progress.value = null
        }
    }
}
