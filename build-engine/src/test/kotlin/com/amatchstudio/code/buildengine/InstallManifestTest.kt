package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class InstallManifestTest {

    private fun spec(vararg files: String, tool: String = "fake") = ManifestSpec(tool, "1.0", "test", files.toList())

    private fun tempRoot(): File = Files.createTempDirectory("manifest").toFile()

    @Test
    fun `manifesto gravado e verificado como Ok`() {
        val root = tempRoot()
        File(root, "bin").mkdirs()
        File(root, "bin/tool").writeText("binario")
        InstallManifestStore.write(root, spec("bin/tool"))
        assertIs<ManifestVerification.Ok>(InstallManifestStore.verify(root, "fake"))
        assertEquals("fake", InstallManifestStore.read(root, "fake")?.toolId)
    }

    @Test
    fun `sem manifesto retorna Missing`() {
        assertIs<ManifestVerification.Missing>(InstallManifestStore.verify(tempRoot(), "fake"))
    }

    @Test
    fun `arquivo alterado ou removido invalida o manifesto`() {
        val root = tempRoot()
        File(root, "a").writeText("1")
        File(root, "b").writeText("2")
        InstallManifestStore.write(root, spec("a", "b"))
        File(root, "a").writeText("alterado")
        File(root, "b").delete()
        val result = InstallManifestStore.verify(root, "fake")
        assertIs<ManifestVerification.Invalid>(result)
        assertEquals(2, result.problems.size)
    }

    @Test
    fun `gravar manifesto com arquivo obrigatorio ausente falha`() {
        assertFailsWith<BuildEngineException> { InstallManifestStore.write(tempRoot(), spec("nao-existe")) }
    }

    @Test
    fun `ferramentas que dividem a mesma pasta tem manifestos independentes`() {
        val root = tempRoot()
        File(root, "aapt2").writeText("a")
        File(root, "android.jar").writeText("j")
        InstallManifestStore.write(root, spec("aapt2", tool = "aapt2"))
        InstallManifestStore.write(root, spec("android.jar", tool = "android-jar"))
        File(root, "android.jar").writeText("corrompido")
        assertIs<ManifestVerification.Ok>(InstallManifestStore.verify(root, "aapt2"))
        assertIs<ManifestVerification.Invalid>(InstallManifestStore.verify(root, "android-jar"))
    }

    @Test
    fun `provisionador reinstala quando o manifesto esta invalido sem apagar outros arquivos da pasta`() {
        val root = tempRoot()
        var installs = 0
        val installer = object : ToolchainInstaller {
            override fun install(installRootDir: File) {
                installs++
                File(installRootDir, "bin").mkdirs()
                File(installRootDir, "bin/tool").writeText("ok")
            }
        }
        val binary = File(root, "bin/tool")
        val provisioner = CachingToolchainProvisioner(binary.absolutePath, root, installer, manifest = spec("bin/tool"))

        provisioner.ensureAvailable()
        assertEquals(1, installs)
        // Algo que o usuario importou na mesma pasta (ex.: sysroot do NDK) nao pode ser perdido.
        File(root, "sysroot").mkdirs()
        File(root, "sysroot/stdio.h").writeText("header")

        provisioner.ensureAvailable() // intacto: nao reinstala
        assertEquals(1, installs)

        binary.writeText("corrompido")
        provisioner.ensureAvailable() // hash diferente: reinstala
        assertEquals(2, installs)
        assertEquals("ok", binary.readText())
        assertTrue(InstallManifestStore.verify(root, "fake") is ManifestVerification.Ok)
        assertEquals("header", File(root, "sysroot/stdio.h").readText())
    }

    @Test
    fun `sem manifesto o comportamento antigo e mantido`() {
        val root = tempRoot()
        File(root, "bin").mkdirs()
        val binary = File(root, "bin/tool").apply { writeText("x") }
        var installs = 0
        val installer = object : ToolchainInstaller {
            override fun install(installRootDir: File) { installs++ }
        }
        CachingToolchainProvisioner(binary.absolutePath, root, installer).ensureAvailable()
        assertEquals(0, installs)
    }
}
