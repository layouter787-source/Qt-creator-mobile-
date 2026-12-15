package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependency
import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildDependencyScope
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspace
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QBuildDependencyResolverTest {
    @Test
    fun `resolves module Maven and local JAR classpaths separately`() {
        val root = Files.createTempDirectory("qbuild-workspace").toFile()
        File(root, "app/libs").mkdirs()
        File(root, "app/libs/local.jar").writeText("local-jar")
        File(root, "feature").mkdirs()

        val workspace = BuildWorkspace(
            1,
            "test-workspace",
            listOf(
                BuildModule(
                    "feature", "feature", BuildModuleType.JAVA_LIBRARY,
                    dependencies = listOf(
                        BuildDependency(BuildDependencyKind.MAVEN, "org.demo:shared:1", BuildDependencyScope.API)
                    ),
                ),
                BuildModule(
                    "app", "app", BuildModuleType.ANDROID_APP, "org.demo.app", 26,
                    listOf(
                        BuildDependency(BuildDependencyKind.PROJECT, "feature", BuildDependencyScope.IMPLEMENTATION),
                        BuildDependency(BuildDependencyKind.MAVEN, "org.demo:android-lib:2", BuildDependencyScope.IMPLEMENTATION),
                        BuildDependency(BuildDependencyKind.FILE, "libs/local.jar", BuildDependencyScope.COMPILE_ONLY),
                    ),
                ),
            ),
        )
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val coordinatePath = url.substringAfter("https://repo.test/")
                val payload = if (coordinatePath.endsWith(".pom")) {
                    val parts = coordinatePath.split('/')
                    val group = parts.dropLast(3).joinToString(".")
                    val artifact = parts[parts.size - 3]
                    val version = parts[parts.size - 2]
                    """<project><groupId>$group</groupId><artifactId>$artifact</artifactId><version>$version</version></project>"""
                } else {
                    "jar:" + coordinatePath
                }
                destination.parentFile?.mkdirs()
                destination.writeText(payload)
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }
        val resolver = QBuildDependencyResolver { cache ->
            MavenDependencyResolver(cache, downloader, listOf(MavenRepository("test", "https://repo.test")))
        }

        val result = resolver.resolve(root, plan, File(root, ".qbuild-cache"))
        val app = result.single { it.moduleId == "app" }
        val feature = result.single { it.moduleId == "feature" }

        assertEquals(3, app.compileClasspath.size)
        assertEquals(2, app.runtimeClasspath.size)
        assertTrue(app.compileClasspath.any { it.name == "local.jar" })
        assertEquals(1, feature.compileClasspath.size)
        assertEquals("shared-1.jar", feature.compileClasspath.single().name)
    }

    @Test
    fun `keeps AAR resources and JNI available separately from the classpath`() {
        val root = Files.createTempDirectory("qbuild-local-aar").toFile()
        File(root, "app/libs").mkdirs()
        val aar = File(root, "app/libs/feature.aar")
        java.util.zip.ZipOutputStream(aar.outputStream()).use { zip ->
            fun entry(name: String, value: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
            entry("classes.jar", "bytecode")
            entry("res/values/test.xml", "<resources/>")
            entry("jni/arm64-v8a/libfeature.so", "native")
            entry("AndroidManifest.xml", "<manifest/>")
        }
        val workspace = BuildWorkspace(
            1,
            "aar-workspace",
            listOf(
                BuildModule(
                    "app", "app", BuildModuleType.ANDROID_APP, "org.demo.app", 26,
                    listOf(BuildDependency(BuildDependencyKind.FILE, "libs/feature.aar")),
                )
            ),
        )
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val result = QBuildDependencyResolver { cache ->
            MavenDependencyResolver(cache, object : Downloader {
                override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                    throw IOException("No Maven downloads expected")
                }
            }, listOf(MavenRepository("test", "https://repo.test")))
        }.resolve(root, plan, File(root, ".qbuild-cache")).single()

        assertEquals(1, result.compileClasspath.size)
        assertEquals(1, result.runtimeClasspath.size)
        assertEquals(1, result.aarDependencies.size)
        assertEquals(1, result.aarDependencies.single().contents.jniLibraries["arm64-v8a"]?.size)
        assertTrue(result.aarDependencies.single().contents.resourcesDirectory!!.isDirectory)
    }

    @Test
    fun `implementation dependencies of a project library are hidden from consumer compile classpath`() {
        val root = Files.createTempDirectory("qbuild-api-visibility").toFile()
        File(root, "feature").mkdirs()
        val workspace = BuildWorkspace(
            1,
            "api-visibility",
            listOf(
                BuildModule(
                    "app", "app", BuildModuleType.ANDROID_APP, "demo.app", 26,
                    listOf(BuildDependency(BuildDependencyKind.PROJECT, "feature")),
                ),
                BuildModule(
                    "feature", "feature", BuildModuleType.JAVA_LIBRARY,
                    dependencies = listOf(
                        BuildDependency(BuildDependencyKind.MAVEN, "org.demo:public-api:1", BuildDependencyScope.API),
                        BuildDependency(BuildDependencyKind.MAVEN, "org.demo:private-impl:1", BuildDependencyScope.IMPLEMENTATION),
                    ),
                ),
            ),
        )
        val plan = ModuleBuildPlanner.plan(workspace, "app")
        val downloader = object : Downloader {
            override fun download(url: String, destination: File, listener: DownloadProgressListener) {
                val path = url.substringAfter("https://repo.test/")
                val parts = path.split('/')
                val group = parts.dropLast(3).joinToString(".")
                val artifact = parts[parts.size - 3]
                val version = parts[parts.size - 2]
                val payload = if (path.endsWith(".pom")) {
                    "<project><groupId>$group</groupId><artifactId>$artifact</artifactId><version>$version</version></project>"
                } else {
                    "jar:$path"
                }
                destination.parentFile?.mkdirs()
                destination.writeText(payload)
                listener.onProgress(DownloadProgress(destination.length(), destination.length()))
            }
        }
        val resolver = QBuildDependencyResolver { cache ->
            MavenDependencyResolver(cache, downloader, listOf(MavenRepository("test", "https://repo.test")))
        }

        val app = resolver.resolve(root, plan, File(root, ".qbuild-cache")).single { it.moduleId == "app" }

        assertTrue(app.compileClasspath.any { it.name == "public-api-1.jar" })
        assertTrue(app.runtimeClasspath.any { it.name == "public-api-1.jar" })
        assertTrue(app.runtimeClasspath.any { it.name == "private-impl-1.jar" })
        assertTrue(app.compileClasspath.none { it.name == "private-impl-1.jar" })
    }

}
