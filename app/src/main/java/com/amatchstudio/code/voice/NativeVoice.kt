package com.amatchstudio.code.voice

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * O motor sherpa-onnx, que só quem dita sem internet descarrega. Vem do pacote oficial do projeto, mas
 * apenas os bytes deste processador: cerca de 11 MB em vez de 58. Cada ficheiro é conferido por SHA-256.
 */
internal object NativeVoice {
    private const val PACKAGE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar"

    private class Part(val name: String, val offset: Long, val compressed: Int, val sha256: String)

    private val parts = mapOf(
        "arm64-v8a" to listOf(
            Part("libonnxruntime.so", 245_919, 7_960_089, "33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1"),
            Part("libsherpa-onnx-jni.so", 11_368_862, 2_779_976, "1df70a2f964d0a5d0ecc91c68fb989c2d3e65a012da20d64e7118994dac49853"),
        ),
        "armeabi-v7a" to listOf(
            Part("libonnxruntime.so", 14_148_949, 7_229_435, "7a8f17a707e52e0ac3a026be319272876d9eae61f4bb19585292772d785f7744"),
            Part("libsherpa-onnx-jni.so", 24_267_278, 2_608_031, "cbaec3cc0cf65544eac1975e5f8bca1683d35d9d713ee6318fe67f67f35310f3"),
        ),
        "x86_64" to listOf(
            Part("libonnxruntime.so", 42_612_044, 8_937_970, "087e84297cad64acb823c3d901d6e0cc934e91add7cdb20da802cd1c0bea5c3e"),
            Part("libsherpa-onnx-jni.so", 55_025_428, 3_089_833, "cb12a3815a347ab7b2f36a9d2fcbd5f328ee2726af841903a699e3f855368b85"),
        ),
    )
    // Este processo corre com a primeira ABI do APK que o aparelho aceita, e uma biblioteca de outra não abre.
    private val abi = (if (android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).firstOrNull { it in parts }
    private var loaded = false

    private fun folder(context: Context) = File(context.filesDir, "voice/engine-2.0.4-$abi")

    val supported get() = abi != null
    val downloadBytes: Long get() = parts[abi].orEmpty().sumOf { it.compressed.toLong() }
    fun isInstalled(context: Context) = abi != null && parts.getValue(abi).all { File(folder(context), it.name).isFile }

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        // A ordem conta: a segunda biblioteca usa a primeira.
        parts.getValue(checkNotNull(abi)).forEach { System.load(File(folder(context), it.name).path) }
        loaded = true
    }

    fun install(context: Context, onBytes: (Long) -> Unit) {
        val folder = folder(context).apply { mkdirs() }
        var before = 0L
        parts.getValue(abi ?: throw IOException("O ditado sem internet não existe para este processador.")).forEach { part ->
            val target = File(folder, part.name)
            if (!target.isFile) {
                val packed = fetch(part) { onBytes(before + it) }
                val temporary = File(folder, part.name + ".part")
                InflaterInputStream(packed.inputStream(), Inflater(true)).use { input -> temporary.outputStream().use { input.copyTo(it) } }
                if (VoiceModels.sha256(temporary) != part.sha256) { temporary.delete(); throw IOException("O motor de voz chegou danificado. Tenta outra vez.") }
                if (!temporary.renameTo(target)) throw IOException("Não foi possível guardar o motor de voz.")
            }
            before += part.compressed
        }
    }

    private fun fetch(part: Part, onBytes: (Long) -> Unit): ByteArray {
        val data = ByteArray(part.compressed)
        var done = 0
        var failures = 0
        while (done < data.size) {
            val connection = URL(PACKAGE).openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Range", "bytes=${part.offset + done}-${part.offset + data.size - 1}")
            val start = done
            try {
                if (connection.responseCode != 206) throw IOException("HTTP ${connection.responseCode}")
                connection.inputStream.use { input ->
                    while (done < data.size) {
                        val count = input.read(data, done, minOf(1 shl 16, data.size - done))
                        if (count < 0) break
                        done += count
                        onBytes(done.toLong())
                    }
                }
            } catch (failure: IOException) {
                failures = if (done > start) 1 else failures + 1
                if (failures > 4) throw IOException("A transferência parou: ${failure.message}.", failure)
                Thread.sleep(1_500L * failures)
            } finally {
                connection.disconnect()
            }
        }
        return data
    }
}
