package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KotlinInstallerTest {
    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("amatch-kotlin-installer-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun zipBytes(entries: Map<String, String>): ByteArray =
        zipBytesWithBinaryEntries(entries.mapValues { it.value.toByteArray() })

    private fun zipBytesWithBinaryEntries(entries: Map<String, ByteArray>): ByteArray {
        val f = File(tempDir, "z-${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        val bytes = f.readBytes()
        f.delete()
        return bytes
    }

    private fun aarBytes(classesJarContent: String): ByteArray {
        val innerJar = File(tempDir, "inner-${System.nanoTime()}.jar")
        ZipOutputStream(innerJar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("dummy.class"))
            zip.write(classesJarContent.toByteArray())
            zip.closeEntry()
        }
        val jarBytes = innerJar.readBytes()
        innerJar.delete()
        val aar = File(tempDir, "a-${System.nanoTime()}.aar")
        ZipOutputStream(aar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.jar"))
            zip.write(jarBytes)
            zip.closeEntry()
        }
        val bytes = aar.readBytes()
        aar.delete()
        return bytes
    }

    private val fakeKotlinRelease = """
        { "assets": [ { "name": "kotlin-compiler-2.5.0.zip", "browser_download_url": "https://example.com/kotlin-compiler-2.5.0.zip" } ] }
    """.trimIndent()

    @Test
    fun `Compose Android artifacts follow the app BOM instead of one shared version`() {
        val versions = ComposeMaterial3Artifacts.artifacts.associate { (coordinate, _, _) ->
            coordinate.artifact to coordinate.version
        }
        assertEquals("1.10.0", versions["ui-android"])
        assertEquals("1.4.0", versions["material3-android"])
        assertEquals("1.7.8", versions["material-icons-core-android"])
        assertEquals("2025.12.01", ComposeMaterial3Artifacts.COMPOSE_BOM_VERSION)
    }

    @Test
    fun `maven artifact downloader forwards byte progress`() {
        val observed = mutableListOf<DownloadProgress>()
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                listener.onProgress(DownloadProgress(1L, 2L))
            }
        }

        MavenArtifactDownloader(downloader).download(
            MavenArtifactDownloader.MAVEN_CENTRAL,
            MavenCoordinate("org.example", "library", "1.0"),
            "jar",
            File(tempDir, "library.jar"),
            DownloadProgressListener { observed += it },
        )

        assertEquals(listOf(DownloadProgress(1L, 2L)), observed)
    }

    @Test
    fun `installs the compiler jars and Compose libraries`() {
        val jansiJar = zipBytes(
            mapOf(
                "org/fusesource/jansi/internal/native/Linux/arm64/libjansi.so" to "glibc native bytes",
                "org/fusesource/jansi/AnsiConsole.class" to "JAnsi class bytes",
            )
        )
        val compilerZip = zipBytesWithBinaryEntries(
            mapOf(
                "kotlinc/bin/kotlinc" to "fake launcher".toByteArray(),
                "kotlinc/lib/kotlin-preloader.jar" to "preloader bytes".toByteArray(),
                "kotlinc/lib/kotlin-compiler.jar" to "compiler bytes".toByteArray(),
                "kotlinc/lib/jansi-2.4.0.jar" to jansiJar,
            )
        )
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val bytes = when {
                    url.endsWith("kotlin-compiler-2.5.0.zip") -> compilerZip
                    url.endsWith(".aar") -> aarBytes("class bytes for ${url.substringAfterLast('/')}")
                    else -> "jar bytes for ${url.substringAfterLast('/')}".toByteArray()
                }
                destination.writeBytes(bytes)
                listener.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            }
        }
        val progress = mutableListOf<Float>()
        val stages = mutableListOf<ToolchainStage>()
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
            progressListener = DownloadProgressListener { progress += it.fraction },
            stageListener = ToolchainStageListener { stages += it },
        )
        val installRoot = File(tempDir, "kotlin")
        installer.install(installRoot)

        assertTrue(File(installRoot, "lib/kotlin-compiler.jar").isFile)
        assertTrue(File(installRoot, "lib/kotlin-preloader.jar").isFile)
        assertTrue(File(installRoot, ".kotlin-version").readText() == ComposeMaterial3Artifacts.KOTLIN_VERSION)
        assertTrue(File(installRoot, ".compose-bom-version").readText() == ComposeMaterial3Artifacts.COMPOSE_BOM_VERSION)
        assertTrue(File(installRoot, "bin/kotlinc").isFile)
        ZipFile(File(installRoot, "lib/jansi-2.4.0.jar")).use { jansi ->
            assertTrue(jansi.getEntry("org/fusesource/jansi/internal/native/Linux/arm64/libjansi.so") == null)
            assertTrue(jansi.getEntry("org/fusesource/jansi/AnsiConsole.class") != null)
        }
        val libsDir = File(installRoot, "compose-libs")
        assertTrue(File(libsDir, "runtime-android-1.10.0.jar").exists())
        assertTrue(File(libsDir, "material3-android-1.4.0.jar").exists())
        assertTrue(File(libsDir, "material-icons-core-android-1.7.8.jar").exists())
        assertTrue(libsDir.listFiles().orEmpty().none { it.isDirectory && it.name.endsWith("-aar") })
        assertTrue(File(libsDir, "kotlin-stdlib-2.5.0.jar").exists())
        assertTrue(File(libsDir, "kotlin-compose-compiler-plugin-embeddable-2.5.0.jar").exists())
        assertTrue(progress.zipWithNext().all { (before, after) -> after >= before })
        assertTrue(stages.indexOf(ToolchainStage.DOWNLOADING) < stages.indexOf(ToolchainStage.EXTRACTING))
        assertTrue(stages.lastIndexOf(ToolchainStage.DOWNLOADING) > stages.indexOf(ToolchainStage.EXTRACTING))
    }

    @Test
    fun `uses the bundled compiler archive and only downloads Compose dependencies`() {
        val compilerZip = zipBytes(
            mapOf(
                "kotlinc/bin/kotlinc" to "fake launcher",
                "kotlinc/lib/kotlin-preloader.jar" to "preloader bytes",
                "kotlinc/lib/kotlin-compiler.jar" to "compiler bytes",
            )
        )
        val downloadedUrls = mutableListOf<String>()
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                downloadedUrls += url
                val bytes = if (url.endsWith(".aar")) {
                    aarBytes("class bytes for ${url.substringAfterLast('/')}")
                } else {
                    "jar bytes for ${url.substringAfterLast('/')}".toByteArray()
                }
                destination.writeBytes(bytes)
                listener.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            }
        }
        val installer = KotlinInstaller(
            bundledCompilerArchive = { compilerZip.inputStream() },
            downloader = downloader,
            mavenDownloader = MavenArtifactDownloader(downloader),
        )
        val installRoot = File(tempDir, "bundled-kotlin")

        installer.install(installRoot)

        assertTrue(File(installRoot, "lib/kotlin-compiler.jar").isFile)
        assertTrue(downloadedUrls.none { it.endsWith("kotlin-compiler-2.5.0.zip") })
        assertTrue(downloadedUrls.any { it.contains("kotlin-compose-compiler-plugin-embeddable") })
    }

    @Test
    fun `rejects a Kotlin distribution without compiler runtime jars`() {
        val compilerZip = zipBytes(mapOf("kotlinc/bin/kotlinc" to "launcher only"))
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                destination.writeBytes(compilerZip)
            }
        }
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            downloader = downloader,
        )

        kotlin.test.assertFailsWith<BuildEngineException> { installer.install(File(tempDir, "broken")) }
    }
}
