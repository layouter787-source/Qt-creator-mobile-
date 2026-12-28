package com.amatchstudio.code.projectmodel

import java.io.File
import java.security.MessageDigest

/**
 * Ícone inicial de um projeto novo: o adaptativo com o robô Android, igual ao que o Android Studio
 * gera (modelo do AOSP, licença Apache 2.0). A partir daqui o ícone é código do projeto: muda-se
 * nos ficheiros de `res/` ou em `android:icon` no manifesto.
 */
object DefaultLauncherIcon {
    const val NAME = "ic_launcher"
    val RES_DIRECTORIES = listOf("app/src/main/res", "src/main/res", "res")

    /** Impressões digitais dos PNG genéricos que versões antigas da app punham nos projetos. */
    private val LEGACY = setOf(
        "0335ce6d779bfc06b02d96b9812f4340e6343cbb739a1207bbfc3475fbece3b9",
        "d648a19026cdf1ce7944a5392ebeb12f038f3fa01109c770597cef84beec2712",
        "c675efa585ec3092f148aa0f76b02bb1b6a1fbe432187eecf6870f8cdf3fb040",
        "961c770a0267345d8dd218f2bc3281b387719a70f9b1d03d65ec6493486a2eb6",
        "15c06dcd6a5cd36d0eefbe36f59c1e792544fad53766de042a98bb1d5370986b",
    )

    fun ensure(projectDir: File) {
        val res = File(projectDir, "res")
        val launchers = RES_DIRECTORIES.map { File(projectDir, it) }.filter(File::isDirectory).flatMap { root ->
            root.walkTopDown().maxDepth(2).filter { it.isFile && it.nameWithoutExtension == NAME }.toList()
        }
        val (legacy, others) = launchers.partition { it.extension == "png" && sha256(it) in LEGACY }
        val (generated, custom) = others.partition { it.extension == "xml" && it.readText() == ADAPTIVE }
        legacy.forEach { it.delete(); it.parentFile?.takeIf { dir -> dir.list().isNullOrEmpty() }?.delete() }
        if (custom.isNotEmpty()) {
            // Um adaptativo tem prioridade no Android: o nosso não pode tapar a imagem do utilizador.
            generated.forEach { it.delete() }
            return
        }
        if (generated.isNotEmpty()) return
        write(File(res, "drawable/ic_launcher_background.xml"), BACKGROUND)
        write(File(res, "drawable/ic_launcher_foreground.xml"), FOREGROUND)
        write(File(res, "mipmap-anydpi-v26/$NAME.xml"), ADAPTIVE)
        write(File(res, "mipmap-anydpi-v26/${NAME}_round.xml"), ADAPTIVE)
    }

    private fun write(file: File, text: String) {
        if (file.exists()) return
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private const val ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""

    private val BACKGROUND = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="#3DDC84"
        android:pathData="M0,0h108v108h-108z" />
""")
        val lines = (9..99 step 10).flatMap { listOf("M$it,0L$it,108", "M0,${it}L108,$it") } +
            listOf(29, 39, 49, 59, 69, 79).flatMap { listOf("M19,${it}L89,$it", "M$it,19L$it,89") }
        lines.forEach {
            append("""    <path
        android:pathData="$it"
        android:strokeWidth="0.8"
        android:strokeColor="#33FFFFFF" />
""")
        }
        append("</vector>\n")
    }

    private const val FOREGROUND = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M31,63.928c0,0 6.4,-11 12.1,-13.1c7.2,-2.6 26,-1.4 26,-1.4l38.1,38.1L107,108.928l-32,-1L31,63.928z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:endX="85.84757"
                android:endY="92.4963"
                android:startX="42.9492"
                android:startY="49.59793"
                android:type="linear">
                <item android:color="#44000000" android:offset="0.0" />
                <item android:color="#00000000" android:offset="1.0" />
            </gradient>
        </aapt:attr>
    </path>
    <path
        android:fillColor="#FFFFFF"
        android:fillType="nonZero"
        android:pathData="M65.3,45.828l3.8,-6.6c0.2,-0.4 0.1,-0.9 -0.3,-1.1c-0.4,-0.2 -0.9,-0.1 -1.1,0.3l-3.9,6.7c-6.3,-2.8 -13.4,-2.8 -19.7,0l-3.9,-6.7c-0.2,-0.4 -0.7,-0.5 -1.1,-0.3C38.8,38.328 38.7,38.828 38.9,39.228l3.8,6.6C36.2,49.428 31.7,56.028 31,63.928h46C76.3,56.028 71.8,49.428 65.3,45.828zM43.4,57.328c-0.8,0 -1.5,-0.5 -1.8,-1.2c-0.3,-0.7 -0.1,-1.5 0.4,-2.1c0.5,-0.5 1.4,-0.7 2.1,-0.4c0.7,0.3 1.2,1 1.2,1.8C45.3,56.528 44.5,57.328 43.4,57.328L43.4,57.328zM64.6,57.328c-0.8,0 -1.5,-0.5 -1.8,-1.2s-0.1,-1.5 0.4,-2.1c0.5,-0.5 1.4,-0.7 2.1,-0.4c0.7,0.3 1.2,1 1.2,1.8C66.5,56.528 65.6,57.328 64.6,57.328L64.6,57.328z"
        android:strokeWidth="1"
        android:strokeColor="#00000000" />
</vector>
"""
}
