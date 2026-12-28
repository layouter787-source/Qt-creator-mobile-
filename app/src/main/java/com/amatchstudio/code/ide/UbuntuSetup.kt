package com.amatchstudio.code.ide

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A instalação do Ubuntu. Vive com a app e não com um ecrã: mudar de separador não a perde nem começa outra. */
internal object UbuntuSetup {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())

    var running by mutableStateOf(false)
        private set
    var progress by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
        private set

    /** Verdadeiro desde o fim de uma instalação até um terminal abrir o Ubuntu com [takeFinished]. */
    var finished by mutableStateOf(false)
        private set

    fun takeFinished(): Boolean = finished.also { finished = false }

    fun start(context: Context) {
        if (running) return
        val installer = UbuntuAndroidInstaller(context.applicationContext)
        running = true
        error = null
        progress = "A preparar o ambiente Ubuntu ARM64…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    installer.install { step -> main.post { if (running) progress = step } }
                }
                progress = "Ubuntu " + result.ubuntuVersion + " preparado."
                finished = true
            } catch (failure: Exception) {
                error = failure.message ?: failure.javaClass.simpleName
                progress = ""
            } finally {
                running = false
            }
        }
    }
}
