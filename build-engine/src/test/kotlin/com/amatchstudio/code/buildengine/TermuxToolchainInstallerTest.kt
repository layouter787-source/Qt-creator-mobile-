package com.amatchstudio.code.buildengine

import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TermuxToolchainInstallerTest {

    // Alias do applicationId real (com.amatch): 31 caracteres, o limite exato do prefixo Termux.
    private val alias = "/data/data/com.amatch/files/usr"
    private val paddedAlias = alias

    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("amatch-termux-installer-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    /** .deb real (ar + tar.xz) contendo um binario fake com o prefixo Termux embutido, como no binario de verdade. */
    private fun buildFakeDeb(binaryContentSuffix: String, paddingBytes: Int = 0): ByteArray {
        val embeddedPath = TermuxConstants.PREFIX + "/lib"
        val content = "START-$binaryContentSuffix".toByteArray() + embeddedPath.toByteArray() +
            "-END-$binaryContentSuffix".toByteArray() + ByteArray(paddingBytes).also {
                java.util.Random(binaryContentSuffix.hashCode().toLong()).nextBytes(it)
            }

        val tarBytes = ByteArrayOutputStream().also { buffer ->
            TarArchiveOutputStream(buffer).use { tar ->
                val entry = TarArchiveEntry("./usr/bin/$binaryContentSuffix")
                entry.size = content.size.toLong()
                entry.mode = "100755".toInt(8)
                tar.putArchiveEntry(entry)
                tar.write(content)
                tar.closeArchiveEntry()
            }
        }.toByteArray()

        val xzBytes = ByteArrayOutputStream().also { buffer ->
            XZCompressorOutputStream(buffer).use { it.write(tarBytes) }
        }.toByteArray()

        return ByteArrayOutputStream().also { buffer ->
            ArArchiveOutputStream(buffer).use { ar ->
                ar.putArchiveEntry(ArArchiveEntry("data.tar.xz", xzBytes.size.toLong()))
                ar.write(xzBytes)
                ar.closeArchiveEntry()
            }
        }.toByteArray()
    }

    /** Indice fake real (parseia texto de verdade), simulando clang dependendo de libc++. */
    private fun fakeIndexResolver(debs: Map<String, ByteArray> = bothDebs()) = TermuxPackageIndexResolver(
        TextFetcher {
            val libcSize = debs.getValue("pool/libc++.deb").size
            val clangSize = debs.getValue("pool/clang.deb").size
            """
                    Package: libc++
                    Version: 1.0
                    Size: $libcSize
                    Filename: pool/libc++.deb

                    Package: clang
                    Version: 1.0
                    Size: $clangSize
                    Depends: libc++
                    Filename: pool/clang.deb
                """.trimIndent()
        }
    )

    private class CountingDownloader(private val debsByUrlSuffix: Map<String, ByteArray>) : Downloader {
        var calls = 0
        override fun download(url: String, destination: File, listener: DownloadProgressListener) {
            calls++
            val bytes = debsByUrlSuffix.entries.first { url.endsWith(it.key) }.value
            destination.writeBytes(bytes)
            listener.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
        }
    }

    private fun bothDebs() = mapOf(
        "pool/clang.deb" to buildFakeDeb("clang", paddingBytes = 64 * 1024),
        "pool/libc++.deb" to buildFakeDeb("libc++"),
    )

    @Test
    fun `downloads every dependency, extracts and patches the termux prefix with the short alias`() {
        val debs = bothDebs()
        val installRoot = File(tempDir, "cpp")
        val installer = TermuxToolchainInstaller(
            indexResolver = fakeIndexResolver(debs),
            downloader = CountingDownloader(debs),
            prefixAlias = alias,
            linkAlias = false, // nao criar /data/data/... na maquina de CI
        )

        installer.install(installRoot)

        val clang = File(installRoot, "usr/bin/clang")
        val libcxx = File(installRoot, "usr/bin/libc++")
        assertTrue(clang.exists())
        assertTrue(libcxx.exists())

        val clangContent = clang.readBytes().toString(Charsets.US_ASCII)
        assertFalse(clangContent.contains("com.termux"))
        assertTrue(clangContent.contains("$paddedAlias/lib"))
        assertTrue(clangContent.contains("START-clang"))
        assertTrue(clangContent.contains("END-clang"))

        val libcxxContent = libcxx.readBytes().toString(Charsets.US_ASCII)
        assertFalse(libcxxContent.contains("com.termux"))
    }

    @Test
    fun `reports downloading first and never repeats a stage`() {
        val debs = bothDebs()
        val stages = mutableListOf<ToolchainStage>()
        val installer = TermuxToolchainInstaller(
            indexResolver = fakeIndexResolver(debs),
            downloader = CountingDownloader(debs),
            prefixAlias = alias,
            linkAlias = false,
            stageListener = ToolchainStageListener { stages += it },
        )

        installer.install(File(tempDir, "cpp"))

        // Os pacotes descarregam-se em paralelo com a extração: o número de alternâncias depende da rede.
        assertEquals(ToolchainStage.DOWNLOADING, stages.first())
        assertEquals(ToolchainStage.EXTRACTING, stages.last())
        assertTrue(stages.zipWithNext().all { (a, b) -> a != b }, "$stages")
    }

    @Test
    fun `weights download progress by deb size instead of package count`() {
        val debs = bothDebs()
        val progress = mutableListOf<DownloadProgress>()
        val installer = TermuxToolchainInstaller(
            indexResolver = fakeIndexResolver(debs),
            downloader = CountingDownloader(debs),
            prefixAlias = alias,
            linkAlias = false,
            progressListener = DownloadProgressListener { progress += it },
        )

        installer.install(File(tempDir, "cpp"))

        val expectedAfterLibc = debs.getValue("pool/libc++.deb").size.toFloat() /
            (debs.getValue("pool/libc++.deb").size + debs.getValue("pool/clang.deb").size).toFloat()
        assertTrue(progress.isNotEmpty())
        assertTrue(kotlin.math.abs(expectedAfterLibc - progress.first().fraction) < 0.001f)
        assertTrue(debs.getValue("pool/clang.deb").size > debs.getValue("pool/libc++.deb").size * 10)
    }

    @Test
    fun `cleans up every downloaded deb file after extracting`() {
        val debs = bothDebs()
        val installRoot = File(tempDir, "cpp")
        val installer = TermuxToolchainInstaller(
            indexResolver = fakeIndexResolver(debs),
            downloader = CountingDownloader(debs),
            prefixAlias = alias,
            linkAlias = false,
        )

        installer.install(installRoot)

        val leftovers = installRoot.listFiles { f -> f.name.endsWith(".deb") } ?: emptyArray()
        assertTrue(leftovers.isEmpty())
    }

    @Test
    fun `fails BEFORE downloading anything when the install path cannot fit the termux prefix`() {
        val downloader = CountingDownloader(bothDebs())
        // Sem alias: usa o caminho real (a pasta temporaria, muito mais longa que 31 caracteres).
        val installer = TermuxToolchainInstaller(
            indexResolver = fakeIndexResolver(),
            downloader = downloader,
        )

        val error = assertFailsWith<BuildEngineException> { installer.install(File(tempDir, "cpp")) }

        assertEquals(0, downloader.calls)
        assertTrue(error.message!!.contains("applicationId"))
    }

    @Test
    fun `rejects an alias that is too long, such as the original 23 character package name`() {
        val downloader = CountingDownloader(bothDebs())
        val installer = TermuxToolchainInstaller(
            indexResolver = fakeIndexResolver(),
            downloader = downloader,
            prefixAlias = "/data/data/com.amatchstudio.code/files/usr",
            linkAlias = false,
        )

        assertFailsWith<BuildEngineException> { installer.install(File(tempDir, "cpp")) }
        assertEquals(0, downloader.calls)
    }

    @Test
    fun `the alias linker creates a symlink to the real usr and replaces an older one`() {
        val realUsr = File(tempDir, "real/usr").apply { mkdirs() }
        File(realUsr, "marker.txt").writeText("conteúdo real")
        val aliasLink = File(tempDir, "short/usr")

        PrefixAliasLinker.link(aliasLink, realUsr)
        assertTrue(Files.isSymbolicLink(aliasLink.toPath()))
        assertEquals("conteúdo real", File(aliasLink, "marker.txt").readText())

        // Reinstalar nao pode falhar nem apagar o conteudo real.
        PrefixAliasLinker.link(aliasLink, realUsr)
        assertTrue(Files.isSymbolicLink(aliasLink.toPath()))
        assertEquals("conteúdo real", File(realUsr, "marker.txt").readText())
    }
    @Test
    fun `does not download when any required dependency is unresolved`() {
        val index = """
            Package: clang
            Version: 1.0
            Architecture: aarch64
            Depends: missing-library (>= 2.0)
            Filename: pool/clang.deb
        """.trimIndent()
        val downloader = CountingDownloader(emptyMap())
        val installer = TermuxToolchainInstaller(
            indexResolver = TermuxPackageIndexResolver(TextFetcher { index }),
            downloader = downloader,
            prefixAlias = alias,
            linkAlias = false,
        )

        val error = assertFailsWith<BuildEngineException> { installer.install(File(tempDir, "cpp")) }

        assertTrue(error.message!!.contains("missing-library"))
        assertEquals(0, downloader.calls)
        assertTrue(!File(tempDir, "cpp/.completed-packages").exists())
    }


    @Test
    fun `packages another install already has are not downloaded again`() {
        val debs = bothDebs()
        val clangRoot = File(tempDir, "cpp")
        val toolRoot = File(tempDir, "tool")
        fun install(root: File, pkg: String, shared: File?, index: Map<String, ByteArray> = debs) = CountingDownloader(index).also {
            TermuxToolchainInstaller(
                rootPackage = pkg, indexResolver = fakeIndexResolver(index), downloader = it, prefixAlias = alias, linkAlias = false, sharedRoot = shared,
            ).install(root)
        }.calls

        assertEquals(1, install(clangRoot, "libc++", null))
        assertEquals(1, install(toolRoot, "clang", clangRoot))
        assertTrue(File(toolRoot, "usr/bin/clang").isFile)
        assertFalse(File(toolRoot, "usr/bin/libc++").exists())
        assertTrue(TermuxToolchainInstaller.hasSharedPackages(toolRoot, clangRoot))

        // A outra instalação passou para uma versão nova: esta já não a pode usar e traz a sua.
        val newer = debs + ("pool/libc++.deb" to buildFakeDeb("libc++", paddingBytes = 5000))
        assertEquals(1, install(clangRoot, "libc++", null, newer))
        assertFalse(TermuxToolchainInstaller.hasSharedPackages(toolRoot, clangRoot))
        assertEquals(1, install(toolRoot, "clang", clangRoot))
        assertTrue(File(toolRoot, "usr/bin/libc++").isFile)
        assertTrue(TermuxToolchainInstaller.hasSharedPackages(toolRoot, clangRoot))
    }

    @Test
    fun `an unfinished install shares nothing`() {
        val debs = bothDebs()
        val clangRoot = File(tempDir, "cpp")
        TermuxToolchainInstaller(rootPackage = "libc++", indexResolver = fakeIndexResolver(debs), downloader = CountingDownloader(debs), prefixAlias = alias, linkAlias = false).install(clangRoot)
        File(clangRoot, ".patch-pending").writeText("")
        val downloader = CountingDownloader(debs)
        TermuxToolchainInstaller(indexResolver = fakeIndexResolver(debs), downloader = downloader, prefixAlias = alias, linkAlias = false, sharedRoot = clangRoot).install(File(tempDir, "tool"))
        assertEquals(2, downloader.calls)
    }
}
