package com.amatchstudio.code.preview

import android.content.res.Configuration
import android.util.DisplayMetrics

/** Um ecrã para experimentar, em dp. [density] 0 usa a do próprio telemóvel. */
data class PreviewDevice(val name: String, val width: Int, val height: Int, val density: Int = 0) {
    companion object {
        /** O primeiro é o próprio telemóvel, com o tamanho que ele tiver. */
        fun all(ownWidth: Int, ownHeight: Int) = listOf(
            PreviewDevice("Este telemóvel", minOf(ownWidth, ownHeight), maxOf(ownWidth, ownHeight)),
            PreviewDevice("Telemóvel pequeno", 320, 640, 320),
            PreviewDevice("Telemóvel médio", 360, 800, 480),
            PreviewDevice("Telemóvel grande", 412, 915, 420),
            PreviewDevice("Dobrável aberto", 673, 841, 420),
            PreviewDevice("Tablet", 800, 1280, 320),
        )
    }
}

data class PreviewScreen(val device: PreviewDevice, val landscape: Boolean = false, val dark: Boolean = false, val largeText: Boolean = false) {
    val widthDp: Int get() = if (landscape) device.height else device.width
    val heightDp: Int get() = if (landscape) device.width else device.height

    fun metrics(own: DisplayMetrics) = DisplayMetrics().apply {
        setTo(own)
        densityDpi = device.density.takeIf { it > 0 } ?: own.densityDpi
        density = densityDpi / 160f
        @Suppress("DEPRECATION")
        scaledDensity = density * if (largeText) LARGE else 1f
        widthPixels = (widthDp * density).toInt()
        heightPixels = (heightDp * density).toInt()
    }

    fun configuration(own: Configuration, metrics: DisplayMetrics) = Configuration(own).apply {
        screenWidthDp = widthDp
        screenHeightDp = heightDp
        smallestScreenWidthDp = minOf(widthDp, heightDp)
        orientation = if (widthDp > heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        densityDpi = metrics.densityDpi
        fontScale = if (largeText) LARGE else 1f
        uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val size = when {
            smallestScreenWidthDp >= 720 -> Configuration.SCREENLAYOUT_SIZE_XLARGE
            smallestScreenWidthDp >= 600 -> Configuration.SCREENLAYOUT_SIZE_LARGE
            else -> Configuration.SCREENLAYOUT_SIZE_NORMAL
        }
        screenLayout = screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK.inv() or size
    }

    private companion object { const val LARGE = 1.3f }
}

/** Um APK serve enquanto nada no projeto for mais novo do que ele. Apagar um ficheiro muda a data da pasta. */
internal fun previewIsFresh(project: java.io.File, apk: java.io.File): Boolean {
    if (!apk.isFile) return false
    val built = apk.lastModified()
    return project.walkTopDown()
        .onEnter { it == project || (it.name != "build" && !it.name.startsWith(".")) }
        .none { it != project && it.lastModified() > built }
}
