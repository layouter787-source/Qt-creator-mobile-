package com.amatchstudio.code.buildengine

import java.io.File

/**
 * Escolhe de onde o clang lê os cabeçalhos e bibliotecas do Android.
 *
 * Um NDK oficial importado pelo utilizador (`cpp/sysroot`) tem prioridade. Sem ele serve o próprio
 * prefixo instalado: o pacote `ndk-sysroot` traz os cabeçalhos do NDK (libc, libc++, android/...)
 * e [GRAPHICS_HEADERS_PACKAGE] os de EGL/OpenGL ES, que esse pacote deixa de fora.
 */
object NativeSysroot {
    const val GRAPHICS_HEADERS_PACKAGE = "libglvnd-dev"
    const val GRAPHICS_HEADER = "usr/include/GLES3/gl3.h"
    private val REQUIRED = listOf("usr/include/stdio.h", "usr/include/android/native_activity.h")

    fun importedDir(cppRoot: File): File = File(cppRoot, "sysroot")

    fun isUsable(sysroot: File): Boolean = REQUIRED.all { File(sysroot, it).isFile }

    fun resolve(cppRoot: File): File = importedDir(cppRoot).takeIf(::isUsable) ?: cppRoot

    /** `libc++_shared.so` que tem de ir dentro do APK. */
    fun cppRuntime(cppRoot: File, triple: String = DeviceAbi.current.triple): File {
        val sysroot = resolve(cppRoot)
        return if (sysroot == cppRoot) File(cppRoot, "usr/lib/libc++_shared.so")
        else File(sysroot, "usr/lib/$triple/libc++_shared.so")
    }
}
