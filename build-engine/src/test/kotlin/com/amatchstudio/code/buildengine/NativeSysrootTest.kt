package com.amatchstudio.code.buildengine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class NativeSysrootTest {
    private val root = java.nio.file.Files.createTempDirectory("sysroot").toFile()

    private fun headers(base: File) = listOf("stdio.h", "android/native_activity.h").forEach {
        File(base, "usr/include/$it").apply { parentFile.mkdirs() }.writeText("")
    }

    @Test
    fun `uses the installed prefix when no NDK was imported`() {
        assertFalse(NativeSysroot.isUsable(NativeSysroot.resolve(root)))
        headers(root)
        assertEquals(root, NativeSysroot.resolve(root))
        assertEquals(File(root, "usr/lib/libc++_shared.so"), NativeSysroot.cppRuntime(root))
    }

    @Test
    fun `an imported NDK wins, an incomplete one is ignored`() {
        headers(root)
        val imported = NativeSysroot.importedDir(root).apply { mkdirs() }
        assertEquals(root, NativeSysroot.resolve(root))
        headers(imported)
        assertEquals(imported, NativeSysroot.resolve(root))
        assertEquals(File(imported, "usr/lib/aarch64-linux-android/libc++_shared.so"), NativeSysroot.cppRuntime(root))
    }
}
