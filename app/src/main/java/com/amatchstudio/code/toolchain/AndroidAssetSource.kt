package com.amatchstudio.code.toolchain

import android.content.res.AssetManager
import com.amatchstudio.code.buildengine.BundledAssetSource
import java.io.IOException
import java.io.InputStream

/** Fornece ao build-engine os arquivos embutidos no APK (os assets gerados pelo Gradle). */
class AndroidAssetSource(private val assets: AssetManager) : BundledAssetSource {
    override fun open(path: String): InputStream? = try {
        assets.open(path, AssetManager.ACCESS_STREAMING)
    } catch (_: IOException) {
        null // FileNotFoundException: o arquivo nao esta neste APK
    }
}
