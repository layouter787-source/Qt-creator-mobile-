package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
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

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private val fakeKotlinRelease = """
        { "assets": [ { "name": "kotlin-compiler-2.5.0.zip", "browser_download_url": "https://example.com/kotlin-compiler-2.5.0.zip" } ] }
    """.trimIndent()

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
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
            expectedCompilerSha256 = sha256(compilerZip),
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
        assertTrue(File(libsDir, "runtime-1.12.0.jar").exists())
        assertTrue(File(libsDir, "material3-1.4.0.jar").exists())
        assertTrue(File(libsDir, "kotlin-stdlib-2.5.0.jar").exists())
        assertTrue(File(libsDir, "kotlin-compose-compiler-plugin-embeddable-2.5.0.jar").exists())
    }


    @Test
    fun `falls back to Android variant when Compose metadata AAR has no classes jar`() {
        val compilerZip = zipBytes(
            mapOf(
                "kotlinc/bin/kotlinc" to "fake launcher",
                "kotlinc/lib/kotlin-preloader.jar" to "preloader bytes",
                "kotlinc/lib/kotlin-compiler.jar" to "compiler bytes",
            )
        )
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val bytes = when {
                    url.endsWith("kotlin-compiler-2.5.0.zip") -> compilerZip
                    url.endsWith("/runtime/1.12.0/runtime-1.12.0.aar") -> zipBytes(emptyMap())
                    url.endsWith("/runtime-android/1.12.0/runtime-android-1.12.0.aar") -> aarBytes("android runtime bytecode")
                    url.endsWith(".aar") -> aarBytes("class bytes for ${url.substringAfterLast('/')}")
                    else -> "jar bytes for ${url.substringAfterLast('/')}".toByteArray()
                }
                destination.writeBytes(bytes)
                listener.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            }
        }
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
            expectedCompilerSha256 = sha256(compilerZip),
        )
        val installRoot = File(tempDir, "kotlin-android-variant")
        installer.install(installRoot)

        val runtimeJar = File(installRoot, "compose-libs/runtime-1.12.0.jar")
        assertTrue(runtimeJar.isFile && runtimeJar.length() > 0L)
        ZipFile(runtimeJar).use { jar ->
            assertTrue(jar.getEntry("dummy.class") != null)
        }
        assertTrue(!File(installRoot, "compose-libs/runtime-1.12.0.aar.tmp").exists())
        assertTrue(!File(installRoot, "compose-libs/runtime-1.12.0-aar").exists())
    }

    @Test
    fun `falls back to AndroidX android AAR when the multiplatform coordinate is missing`() {
        val compilerZip = zipBytes(
            mapOf(
                "kotlinc/bin/kotlinc" to "fake launcher",
                "kotlinc/lib/kotlin-preloader.jar" to "preloader bytes",
                "kotlinc/lib/kotlin-compiler.jar" to "compiler bytes",
            )
        )
        var androidIconsRequested = false
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                if (url.endsWith("kotlin-compiler-2.5.0.zip")) {
                    destination.writeBytes(compilerZip)
                } else if (url.contains("/material-icons-core/1.12.0/material-icons-core-1.12.0.aar")) {
                    throw java.io.IOException("Servidor respondeu HTTP 404 para $url")
                } else if (url.contains("/material-icons-core-android/1.12.0/material-icons-core-android-1.12.0.aar")) {
                    androidIconsRequested = true
                    destination.writeBytes(aarBytes("material icons Android bytecode"))
                } else if (url.endsWith(".aar")) {
                    destination.writeBytes(aarBytes("class bytes for ${url.substringAfterLast('/')}"))
                } else {
                    destination.writeBytes("jar bytes for ${url.substringAfterLast('/')} ".toByteArray())
                }
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            mavenDownloader = MavenArtifactDownloader(downloader),
            downloader = downloader,
            expectedCompilerSha256 = sha256(compilerZip),
        )
        val installRoot = File(tempDir, "kotlin-androidx-fallback")
        installer.install(installRoot)

        val iconsJar = File(installRoot, "compose-libs/material-icons-core-1.12.0.jar")
        assertTrue(androidIconsRequested)
        assertTrue(iconsJar.isFile && iconsJar.length() > 0L)
        ZipFile(iconsJar).use { jar -> assertTrue(jar.getEntry("dummy.class") != null) }
    }

    @Test
    fun `rejects a Kotlin compiler archive with an unexpected SHA-256`() {
        val compilerZip = zipBytes(mapOf("kotlinc/bin/kotlinc" to "fake archive"))
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                destination.writeBytes(compilerZip)
            }
        }
        val installer = KotlinInstaller(
            releaseResolver = GitHubReleaseResolver(TextFetcher { fakeKotlinRelease }),
            downloader = downloader,
            expectedCompilerSha256 = "0".repeat(64),
        )
        val error = kotlin.test.assertFailsWith<BuildEngineException> {
            installer.install(File(tempDir, "wrong-checksum"))
        }
        assertTrue(error.message.orEmpty().contains("SHA-256"))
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
            expectedCompilerSha256 = sha256(compilerZip),
        )

        kotlin.test.assertFailsWith<BuildEngineException> { installer.install(File(tempDir, "broken")) }
    }
}
