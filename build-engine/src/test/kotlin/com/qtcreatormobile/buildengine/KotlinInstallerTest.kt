package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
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
        tempDir = Files.createTempDirectory("qtcm-kotlin-installer-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun zipBytes(entryName: String, content: String): ByteArray {
        val file = File(tempDir, "compiler.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(entryName))
            zip.write(content.toByteArray())
            zip.closeEntry()
        }
        return file.readBytes().also { file.delete() }
    }

    private fun aarBytes(content: String): ByteArray {
        val innerJar = File(tempDir, "classes.jar")
        ZipOutputStream(innerJar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("dummy.class"))
            zip.write(content.toByteArray())
            zip.closeEntry()
        }

        val aar = File(tempDir, "library.aar")
        ZipOutputStream(aar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.jar"))
            zip.write(innerJar.readBytes())
            zip.closeEntry()
        }
        innerJar.delete()
        return aar.readBytes().also { aar.delete() }
    }

    @Test
    fun `installs pinned Kotlin and matching Compose dependencies`() {
        val kotlinVersion = ComposeMaterial3Artifacts.KOTLIN_VERSION
        val compilerZip = zipBytes("kotlinc/bin/kotlinc", "fake kotlinc launcher")
        val downloadedUrls = mutableListOf<String>()
        var requestedReleaseUrl: String? = null

        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                downloadedUrls += url
                val bytes = when {
                    url.endsWith("kotlin-compiler-$kotlinVersion.zip") -> compilerZip
                    url.endsWith(".aar") -> aarBytes("classes from ${url.substringAfterLast('/')}")
                    else -> "jar for ${url.substringAfterLast('/')}".toByteArray()
                }
                destination.parentFile?.mkdirs()
                destination.writeBytes(bytes)
                listener.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            }
        }

        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { url ->
                requestedReleaseUrl = url
                """
                    {
                      "tag_name": "v$kotlinVersion",
                      "assets": [{
                        "name": "kotlin-compiler-$kotlinVersion.zip",
                        "browser_download_url": "https://example.com/kotlin-compiler-$kotlinVersion.zip"
                      }]
                    }
                """.trimIndent()
            }),
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
        )

        val installRoot = File(tempDir, "kotlin")
        installer.install(installRoot)

        assertEquals(
            "https://api.github.com/repos/JetBrains/kotlin/releases/tags/v$kotlinVersion",
            requestedReleaseUrl,
        )
        assertEquals(kotlinVersion, ComposeMaterial3Artifacts.composeCompilerPlugin.version)
        assertTrue(File(installRoot, "bin/kotlinc").isFile)
        assertTrue(!File(installRoot, "kotlinc").exists())

        val jars = File(installRoot, "compose-libs")
        val expected = listOf(
            "kotlin-stdlib-$kotlinVersion.jar",
            "kotlin-compose-compiler-plugin-embeddable-$kotlinVersion.jar",
            "runtime-${ComposeMaterial3Artifacts.COMPOSE_VERSION}.jar",
            "material3-${ComposeMaterial3Artifacts.MATERIAL3_VERSION}.jar",
            "activity-compose-${ComposeMaterial3Artifacts.ACTIVITY_VERSION}.jar",
            "lifecycle-runtime-${ComposeMaterial3Artifacts.LIFECYCLE_VERSION}.jar",
            "lifecycle-runtime-compose-${ComposeMaterial3Artifacts.LIFECYCLE_VERSION}.jar",
            "lifecycle-viewmodel-compose-${ComposeMaterial3Artifacts.LIFECYCLE_VERSION}.jar",
        )
        expected.forEach { name -> assertTrue(File(jars, name).isFile, "Missing dependency: $name") }

        assertTrue(downloadedUrls.none { "/releases/latest" in it })
    }
}
