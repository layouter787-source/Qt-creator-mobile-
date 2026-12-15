package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NdkRuntimeAndLinkPathTest {

    @Test
    fun `link adiciona -L para a pasta lib do prefixo do clang`() {
        val config = NdkConfig(clangPath = "/toolchain/cpp/usr/bin/clang", sysrootPath = "/toolchain/cpp/sysroot")
        val task = LinkTask("link:app", "app", setOf("a"), "out/libapp.so")
        val command = CppLinkCommandBuilder.build(task, listOf("a.o"), config)
        val expected = "-L" + File("/toolchain/cpp/usr/lib").absolutePath
        assertTrue(expected in command, "esperava $expected em $command")
    }

    private fun installerThatWrites(vararg names: String, onCall: () -> Unit = {}) = object : ToolchainInstaller {
        override fun install(installRootDir: File) {
            onCall()
            File(installRootDir, "usr/lib").mkdirs()
            names.forEach { File(installRootDir, "usr/lib/$it").writeText("conteudo") }
        }
    }

    @Test
    fun `runtime instalado grava marcador quando as duas bibliotecas existem`() {
        val root = Files.createTempDirectory("rt").toFile()
        var calls = 0
        NdkRuntimeLibrariesInstaller(installerThatWrites("libunwind.a", "libatomic.a") { calls++ }).install(root)
        assertEquals(1, calls)
        assertTrue(File(root, "usr/lib/${NdkRuntimeLibrariesInstaller.READY_MARKER}").isFile)
    }

    @Test
    fun `runtime nao reinstala se as bibliotecas ja existem`() {
        val root = Files.createTempDirectory("rt-ok").toFile()
        File(root, "usr/lib").mkdirs()
        File(root, "usr/lib/libunwind.a").writeText("x")
        File(root, "usr/lib/libatomic.a").writeText("x")
        var calls = 0
        NdkRuntimeLibrariesInstaller(installerThatWrites(onCall = { calls++ })).install(root)
        assertEquals(0, calls)
    }

    @Test
    fun `falha com mensagem clara quando o pacote nao entrega as bibliotecas`() {
        val root = Files.createTempDirectory("rt-bad").toFile()
        val error = assertFailsWith<BuildEngineException> {
            NdkRuntimeLibrariesInstaller(installerThatWrites("libunwind.a")).install(root)
        }
        assertTrue(error.message!!.contains("libatomic.a"))
    }
}
