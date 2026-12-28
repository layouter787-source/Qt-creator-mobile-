package com.amatchstudio.code.buildengine

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MavenDependencyResolverTest {
    private fun pom(body: String) = """<?xml version="1.0"?><project><modelVersion>4.0.0</modelVersion>$body</project>"""

    @Test
    fun `resolves transitive dependencies and skips test scope`() {
        val corePlaceholder = "$" + "{core.version}"
        val files = mapOf(
            "org/demo/app/1/app-1.pom" to pom("""
                <groupId>org.demo</groupId><artifactId>app</artifactId><version>1</version>
                <properties><core.version>2.1</core.version></properties>
                <dependencies>
                  <dependency><groupId>org.demo</groupId><artifactId>core</artifactId><version>$corePlaceholder</version></dependency>
                  <dependency><groupId>org.demo</groupId><artifactId>test-only</artifactId><version>1</version><scope>test</scope></dependency>
                </dependencies>
            """),
            "org/demo/core/2.1/core-2.1.pom" to pom("""
                <groupId>org.demo</groupId><artifactId>core</artifactId><version>2.1</version>
                <dependencies><dependency><groupId>org.demo</groupId><artifactId>leaf</artifactId><version>3</version></dependency></dependencies>
            """),
            "org/demo/leaf/3/leaf-3.pom" to pom("<groupId>org.demo</groupId><artifactId>leaf</artifactId><version>3</version>"),
            "org/demo/app/1/app-1.jar" to "app",
            "org/demo/core/2.1/core-2.1.jar" to "core",
            "org/demo/leaf/3/leaf-3.jar" to "leaf",
        )
        val temp = Files.createTempDirectory("qbuild-maven").toFile()
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val path = url.substringAfter("https://repo.test/")
                destination.parentFile?.mkdirs()
                destination.writeText(files[path] ?: throw IOException("HTTP 404: " + path))
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }

        val result = MavenDependencyResolver(
            File(temp, "cache"), downloader, listOf(MavenRepository("test", "https://repo.test"))
        ).resolve(listOf(MavenDependencyRequest(MavenCoordinate("org.demo", "app", "1"))))

        assertEquals(listOf("app", "core", "leaf"), result.artifacts.map { it.coordinate.artifact })
        assertTrue(result.artifacts.all { it.file.isFile && it.file.length() > 0L })
    }

    @Test
    fun `direct dependency version wins over deeper transitive version`() {
        val files = linkedMapOf<String, String>()
        fun add(coordinate: String, dependencyXml: String = "") {
            val parts = coordinate.split(':')
            val group = parts[0]
            val artifact = parts[1]
            val version = parts[2]
            val base = group.replace('.', '/') + "/" + artifact + "/" + version + "/" + artifact + "-" + version
            files[base + ".pom"] = pom("<groupId>$group</groupId><artifactId>$artifact</artifactId><version>$version</version>$dependencyXml")
            files[base + ".jar"] = "binary:" + coordinate
        }
        add("org.demo:app:1", """
            <dependencies>
              <dependency><groupId>org.demo</groupId><artifactId>bridge</artifactId><version>1</version></dependency>
              <dependency><groupId>org.demo</groupId><artifactId>shared</artifactId><version>2</version></dependency>
            </dependencies>
        """)
        add("org.demo:bridge:1", """
            <dependencies><dependency><groupId>org.demo</groupId><artifactId>shared</artifactId><version>1</version></dependency></dependencies>
        """)
        add("org.demo:shared:1")
        add("org.demo:shared:2")

        val temp = Files.createTempDirectory("qbuild-maven-conflicts").toFile()
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val path = url.substringAfter("https://repo.test/")
                destination.parentFile?.mkdirs()
                destination.writeText(files[path] ?: throw IOException("404: " + path))
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }
        val result = MavenDependencyResolver(
            File(temp, "cache"), downloader, listOf(MavenRepository("test", "https://repo.test"))
        ).resolve(listOf(MavenDependencyRequest(MavenCoordinate("org.demo", "app", "1"))))

        assertEquals("2", result.artifacts.single { it.coordinate.artifact == "shared" }.coordinate.version)
        assertTrue(result.conflicts.any { it.artifact == "shared" && it.selectedVersion == "2" && it.ignoredVersion == "1" })
    }

    @Test
    fun `rejects external entities in POM XML`() {
        val malicious = """<?xml version="1.0"?>
            <!DOCTYPE project [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <project><modelVersion>4.0.0</modelVersion><name>&xxe;</name>
            <groupId>org.demo</groupId><artifactId>bad</artifactId><version>1</version></project>"""
        val files = mapOf(
            "org/demo/bad/1/bad-1.pom" to malicious,
            "org/demo/bad/1/bad-1.jar" to "binary",
        )
        val temp = Files.createTempDirectory("qbuild-maven-xxe").toFile()
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val path = url.substringAfter("https://repo.test/")
                destination.parentFile?.mkdirs()
                destination.writeText(files[path] ?: throw IOException("404"))
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }
        val failure = runCatching {
            MavenDependencyResolver(
                File(temp, "cache"), downloader, listOf(MavenRepository("test", "https://repo.test"))
            ).resolve(listOf(MavenDependencyRequest(MavenCoordinate("org.demo", "bad", "1"))))
        }.exceptionOrNull()

        assertTrue(failure is BuildEngineException)
        assertTrue(failure?.message.orEmpty().contains("POM XML"))
    }

    @Test
    fun `imports BOM dependency management for dependencies without explicit versions`() {
        val files = mapOf(
            "org/demo/app/1/app-1.pom" to pom("""
                <groupId>org.demo</groupId><artifactId>app</artifactId><version>1</version>
                <dependencyManagement><dependencies>
                  <dependency><groupId>org.demo</groupId><artifactId>platform</artifactId><version>1</version><type>pom</type><scope>import</scope></dependency>
                </dependencies></dependencyManagement>
                <dependencies>
                  <dependency><groupId>org.demo</groupId><artifactId>lib</artifactId></dependency>
                </dependencies>
            """),
            "org/demo/platform/1/platform-1.pom" to pom("""
                <groupId>org.demo</groupId><artifactId>platform</artifactId><version>1</version><packaging>pom</packaging>
                <dependencyManagement><dependencies>
                  <dependency><groupId>org.demo</groupId><artifactId>lib</artifactId><version>2</version></dependency>
                </dependencies></dependencyManagement>
            """),
            "org/demo/lib/2/lib-2.pom" to pom("<groupId>org.demo</groupId><artifactId>lib</artifactId><version>2</version>"),
            "org/demo/app/1/app-1.jar" to "app",
            "org/demo/lib/2/lib-2.jar" to "lib",
        )
        val temp = Files.createTempDirectory("qbuild-maven-bom").toFile()
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val path = url.substringAfter("https://repo.test/")
                destination.parentFile?.mkdirs()
                destination.writeText(files[path] ?: throw IOException("404: " + path))
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }

        val result = MavenDependencyResolver(
            File(temp, "cache"), downloader, listOf(MavenRepository("test", "https://repo.test"))
        ).resolve(listOf(MavenDependencyRequest(MavenCoordinate("org.demo", "app", "1"))))

        assertEquals(listOf("app-1.jar", "lib-2.jar"), result.artifacts.map { it.file.name })
        assertTrue(result.artifacts.none { it.coordinate.artifact == "platform" })
    }

    @Test
    fun `highest version wins even when a lower one is nearer and bundled files need no network`() {
        val temp = Files.createTempDirectory("qbuild-maven-highest").toFile()
        val repository = File(temp, "offline")
        fun add(notation: String, dependencies: String = "", packaging: String = "jar") {
            val (group, artifact, version) = notation.split(':')
            val coordinate = MavenCoordinate(group, artifact, version)
            File(repository, coordinate.path("pom")).apply { parentFile.mkdirs() }.writeText(
                pom("<groupId>$group</groupId><artifactId>$artifact</artifactId><version>$version</version><packaging>$packaging</packaging><dependencies>$dependencies</dependencies>"),
            )
            File(repository, coordinate.path(packaging)).writeText(notation)
        }
        fun dependency(artifact: String, version: String, scope: String) =
            "<dependency><groupId>g</groupId><artifactId>$artifact</artifactId><version>$version</version><scope>$scope</scope></dependency>"
        add("g:app:1", dependency("shared", "1.9.0", "runtime") + dependency("bridge", "1", "compile"))
        add("g:bridge:1", dependency("shared", "[1.10.0]", "compile") + dependency("kmp-jvm", "1", "compile") + dependency("kmp-android", "1", "compile"))
        add("g:kmp-jvm:1")
        add("g:kmp-android:1", packaging = "aar")
        add("g:shared:1.9.0", packaging = "aar")
        add("g:shared:1.10.0", packaging = "aar")
        val noNetwork = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) = throw IOException("sem rede: $url")
        }

        val result = MavenDependencyResolver(
            File(temp, "cache"), noNetwork, listOf(MavenRepository("test", "https://repo.test")), offline = OfflineMavenRepository(repository),
        ).resolve(listOf(MavenDependencyRequest(MavenCoordinate("g", "app", "1"))))

        val shared = result.artifacts.single { it.coordinate.artifact == "shared" }
        assertEquals("1.10.0", shared.coordinate.version)
        assertEquals("aar", shared.extension)
        assertEquals("compile", shared.scope)
        assertEquals(listOf("kmp-android"), result.artifacts.map { it.coordinate.artifact }.filter { it.startsWith("kmp") })
    }

    @Test
    fun `orders versions like gradle`() {
        val ordered = listOf("1.0-alpha01", "1.0-rc01", "1.0", "1.0.1", "1.9.0", "1.10.0", "2.0")
        assertEquals(ordered, ordered.shuffled().sortedWith(MavenDependencyResolver.Companion::compareVersions))
    }
}
