package com.amatchstudio.code.buildengine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BundledKotlinInstallerTest {

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun compilerArchive(withCompiler: Boolean = true): ByteArray = zipBytes(
        *buildList {
            if (withCompiler) add("kotlinc/lib/kotlin-compiler.jar" to "compiler".toByteArray())
            add("kotlinc/lib/kotlin-preloader.jar" to "preloader".toByteArray())
            add("kotlinc/bin/kotlinc" to "#!/bin/sh".toByteArray())
        }.toTypedArray(),
    )

    /** Monta o conteudo de assets que o Gradle geraria, com SHA256SUMS coerente. */
    private fun fakeBundle(withCompiler: Boolean = true): MutableMap<String, ByteArray> {
        val assets = LinkedHashMap<String, ByteArray>()
        assets[BundledKotlin.archivePath()] = compilerArchive(withCompiler)
        BundledKotlin.libraryFileNames().forEach { assets[BundledKotlin.libraryPath(it)] = "jar:$it".toByteArray() }
        val sums = StringBuilder()
        assets.forEach { (path, bytes) -> sums.append(sha(bytes)).append("  ").append(bytes.size).append("  ").append(path).append('\n') }
        assets[BundledKotlin.CHECKSUMS] = sums.toString().toByteArray()
        return assets
    }

    private fun sourceOf(assets: Map<String, ByteArray>) =
        BundledAssetSource { path -> assets[path]?.let { ByteArrayInputStream(it) } }

    private fun workDir(): File = Files.createTempDirectory("bundled-kotlin").toFile()

    @Test
    fun `instala o compilador e todas as bibliotecas sem rede`() {
        val parent = workDir()
        val root = File(parent, "kotlin")
        val fractions = mutableListOf<Float>()
        BundledKotlinInstaller(sourceOf(fakeBundle()), progressListener = { fractions += it.fraction }).install(root)

        assertTrue(File(root, "lib/kotlin-compiler.jar").isFile)
        assertTrue(File(root, "lib/kotlin-preloader.jar").isFile)
        BundledKotlin.libraryFileNames().forEach { assertTrue(File(root, "compose-libs/$it").isFile, it) }
        assertEquals(ComposeMaterial3Artifacts.KOTLIN_VERSION, File(root, ".kotlin-version").readText())
        assertTrue(fractions.isNotEmpty() && fractions.last() == 1f)
        // Nenhum arquivo temporario fica para tras.
        assertEquals(listOf("kotlin"), parent.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun `o bundle completo e reconhecido e um bundle incompleto nao`() {
        val full = fakeBundle()
        assertTrue(BundledKotlin.isAvailable(sourceOf(full)))

        val partial = fakeBundle().also { it.remove(BundledKotlin.libraryPath(BundledKotlin.libraryFileNames().first())) }
        assertFalse(BundledKotlin.isAvailable(sourceOf(partial)))

        val noChecksums = fakeBundle().also { it.remove(BundledKotlin.CHECKSUMS) }
        assertFalse(BundledKotlin.isAvailable(sourceOf(noChecksums)))
    }

    @Test
    fun `instalar um bundle incompleto falha dizendo o que falta`() {
        val assets = fakeBundle().also { it.remove(BundledKotlin.archivePath()) }
        val error = assertFailsWith<BuildEngineException> {
            BundledKotlinInstaller(sourceOf(assets)).install(File(workDir(), "kotlin"))
        }
        assertTrue(error.message!!.contains("kotlin-compiler"), error.message)
    }

    @Test
    fun `arquivo corrompido e recusado e nada parcial fica instalado`() {
        val assets = fakeBundle()
        val victim = BundledKotlin.libraryFileNames().last()
        assets[BundledKotlin.libraryPath(victim)] = "adulterado".toByteArray()
        val root = File(workDir(), "kotlin")

        val error = assertFailsWith<BuildEngineException> { BundledKotlinInstaller(sourceOf(assets)).install(root) }

        assertTrue(error.message!!.contains("corrompido"), error.message)
        assertFalse(File(root, "compose-libs/$victim").exists())
        assertFalse(File(root, "compose-libs/$victim.part").exists())
    }

    @Test
    fun `distribuicao sem o compilador e recusada sem tocar na instalacao anterior`() {
        val parent = workDir()
        val root = File(parent, "kotlin")
        File(root, "lib").mkdirs()
        File(root, "lib/old.jar").writeText("antigo")

        assertFailsWith<BuildEngineException> {
            BundledKotlinInstaller(sourceOf(fakeBundle(withCompiler = false))).install(root)
        }
        assertEquals("antigo", File(root, "lib/old.jar").readText())
        assertEquals(listOf("kotlin"), parent.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun `reinstalar por cima substitui a distribuicao antiga`() {
        val parent = workDir()
        val root = File(parent, "kotlin")
        BundledKotlinInstaller(sourceOf(fakeBundle())).install(root)
        File(root, "lib/kotlin-compiler.jar").writeText("corrompido")

        BundledKotlinInstaller(sourceOf(fakeBundle())).install(root)

        assertEquals("compiler", File(root, "lib/kotlin-compiler.jar").readText())
    }
}
