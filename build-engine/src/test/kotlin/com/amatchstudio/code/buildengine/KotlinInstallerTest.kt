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
        assertTrue(File(installRoot, "bin/kotlinc").isFile)
        ZipFile(File(installRoot, "lib/jansi-2.4.0.jar")).use { jansi ->
            assertTrue(jansi.getEntry("org/fusesource/jansi/internal/native/Linux/arm64/libjansi.so") == null)
            assertTrue(jansi.getEntry("org/fusesource/jansi/AnsiConsole.class") != null)
        }
        val libsDir = File(installRoot, "compose-libs")
        assertTrue(File(libsDir, "runtime-android-1.12.0.jar").exists())
        assertTrue(File(libsDir, "material3-android-1.4.0.jar").exists())
        assertTrue(File(libsDir, "kotlin-stdlib-2.5.0.jar").exists())
        assertTrue(File(libsDir, "kotlin-compose-compiler-plugin-embeddable-2.5.0.jar").exists())
        assertTrue(progress.zipWithNext().all { (before, after) -> after >= before })
        assertTrue(stages.indexOf(ToolchainStage.DOWNLOADING) < stages.indexOf(ToolchainStage.EXTRACTING))
        assertTrue(stages.lastIndexOf(ToolchainStage.DOWNLOADING) > stages.indexOf(ToolchainStage.EXTRACTING))
    }

    @Test
    fun `uses concrete Android variants for multiplatform Compose AARs`() {
        val aarArtifacts = ComposeMaterial3Artifacts.artifacts.filter { it.second == "aar" }
        val multiplatformComposeAars = aarArtifacts.filter { it.first.group.startsWith("androidx.compose.") }
        assertTrue(aarArtifacts.isNotEmpty())
        assertTrue(multiplatformComposeAars.isNotEmpty())
        assertTrue(
            multiplatformComposeAars.all { it.first.artifact.endsWith("-android") },
            "Every multiplatform Compose AAR must point to its published Android runtime variant, not the metadata-only root artifact.",
        )
        assertTrue(multiplatformComposeAars.any { it.first.artifact == "runtime-android" })
        assertTrue(multiplatformComposeAars.any { it.first.artifact == "material3-android" })
    }

    @Test
    fun `removes invalid downloaded AAR after extraction failure so retry cannot reuse it`() {
        val compilerZip = zipBytes(
            mapOf(
                "kotlinc/lib/kotlin-preloader.jar" to "preloader",
                "kotlinc/lib/kotlin-compiler.jar" to "compiler",
            )
        )
        val invalidAar = zipBytes(mapOf("AndroidManifest.xml" to "<manifest/>"))
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val bytes = when {
                    url.endsWith("kotlin-compiler-2.5.0.zip") -> compilerZip
                    url.contains("runtime-android-1.12.0.aar") -> invalidAar
                    url.endsWith(".aar") -> aarBytes("classes for " + url.substringAfterLast('/'))
                    else -> "jar bytes".toByteArray()
                }
                destination.writeBytes(bytes)
                listener.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            }
        }
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
        )
        val root = File(tempDir, "broken-aar")
        kotlin.test.assertFailsWith<BuildEngineException> { installer.install(root) }
        val aar = File(root, "compose-libs/runtime-android-1.12.0.aar.tmp")
        assertTrue(!aar.exists(), "The completed invalid AAR must not remain on disk.")
        assertTrue(!File(aar.parentFile, aar.name + ".source").exists(), "The completed source marker must also be removed.")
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
