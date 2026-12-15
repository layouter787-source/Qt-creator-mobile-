package com.amatchstudio.code.ai

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.util.UUID

/** Grava áudio localmente sem iniciar RecognizerIntent, Google app ou diálogo de ditado externo. */
class NativeVoiceRecorder(context: Context) {
    private val output = File(context.cacheDir, "amatch-voice-${UUID.randomUUID()}.m4a")
    private val recorder: MediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MediaRecorder(context)
    } else {
        @Suppress("DEPRECATION")
        MediaRecorder()
    }

    private var started = false
    private var released = false

    fun start() {
        check(!started && !released) { "O gravador já foi iniciado ou libertado." }
        recorder.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(16_000)
            setAudioChannels(1)
            setAudioEncodingBitRate(64_000)
            setOutputFile(output.absolutePath)
            prepare()
            start()
        }
        started = true
    }

    fun stop(): File {
        check(started && !released) { "Não existe gravação ativa." }
        try {
            recorder.stop()
        } finally {
            release()
        }
        check(output.isFile && output.length() > 1_024L) { "A gravação ficou demasiado curta." }
        return output
    }

    fun cancel() {
        if (released) return
        if (started) runCatching { recorder.stop() }
        release()
    }

    private fun release() {
        if (released) return
        released = true
        runCatching { recorder.reset() }
        runCatching { recorder.release() }
    }
}
