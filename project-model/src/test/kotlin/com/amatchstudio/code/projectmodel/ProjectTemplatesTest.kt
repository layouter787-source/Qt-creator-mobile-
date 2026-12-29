package com.amatchstudio.code.projectmodel

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectTemplatesTest {

    private lateinit var root: File

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("amatch-templates-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `every template creates a project that the loader accepts and whose sources exist`() {
        for (template in ProjectTemplates.all) {
            val dir = ProjectTemplates.create(template.id, "Proj-${template.id}", "com.exemplo.app", root)
            val model = ProjectModelLoader.loadFromFile(File(dir, "amatch.project.yaml"))
            assertEquals("Proj-${template.id}", model.name, template.id)
            assertTrue("amatch build" in File(dir, "AGENTS.md").readText(), template.id)
            assertEquals(AndroidSdkLevels.DEFAULT_TARGET_SDK, model.targets.single().targetSdk, template.id)
            assertEquals(AndroidSdkLevels.COMPILE_SDK, model.targets.single().compileSdk, template.id)
            val appGradle = if (template.id == ProjectTemplates.CPP_NATIVE) "" else {
                File(dir, "app/build.gradle.kts").readText()
            }

            if (template.id == ProjectTemplates.CPP_NATIVE) {
                // A pure C/C++ NativeActivity is built by Clang/NDK + AAPT2; it has no JVM/Gradle project.
                listOf(
                    "settings.gradle.kts",
                    "build.gradle.kts",
                    "gradle.properties",
                    "gradle/libs.versions.toml",
                    "gradle/wrapper/gradle-wrapper.properties",
                    "app/build.gradle.kts",
                ).forEach { relative ->
                    assertFalse(File(dir, relative).exists(), "${template.id} must not generate $relative")
                }
            } else {
                assertTrue(File(dir, "settings.gradle.kts").readText().contains("""include(":app")"""), template.id)
                assertTrue(File(dir, "build.gradle.kts").isFile, template.id)
                assertTrue(File(dir, "gradle.properties").isFile, template.id)
                val gradleProperties = File(dir, "gradle.properties").readText()
                assertTrue("org.gradle.caching=true" in gradleProperties, template.id)
                assertTrue("org.gradle.configuration-cache=true" in gradleProperties, template.id)
                assertTrue("kotlin.incremental=true" in gradleProperties, template.id)
                assertTrue(File(dir, "gradle/libs.versions.toml").isFile, template.id)
                val wrapper = File(dir, "gradle/wrapper/gradle-wrapper.properties")
                assertTrue(wrapper.isFile, template.id)
                assertTrue(wrapper.readText().contains("gradle-9.9.4-bin.zip"), template.id)
                val versionCatalog = File(dir, "gradle/libs.versions.toml").readText()
                assertTrue("agp = \"9.5.3\"" in versionCatalog, template.id)
                assertFalse("kotlin-android" in versionCatalog, template.id)
                val rootGradle = File(dir, "build.gradle.kts").readText()
                assertFalse("org.jetbrains.kotlin.android" in rootGradle, template.id)
                assertFalse("org.jetbrains.kotlin.android" in appGradle, template.id)
    
            }
            if (template.id != ProjectTemplates.CPP_NATIVE) {
                assertTrue("java.srcDirs(\"../src/java\")" in appGradle, template.id)
                assertFalse("java.srcDirs(\"../src/java\", \"../src/kotlin\")" in appGradle, template.id)
                if (template.id == ProjectTemplates.KOTLIN || template.id == ProjectTemplates.COMPOSE || template.id == ProjectTemplates.KOTLIN_CPP ||
                    template.id == ProjectTemplates.KOTLIN_JAVA_CPP
                ) {
                    assertTrue("compilerOptions" in appGradle, template.id)
                    assertTrue("kotlin.srcDirs(\"../src/kotlin\")" in appGradle, template.id)
                } else {
                    assertFalse("kotlin.srcDirs" in appGradle, template.id)
                }
                assertTrue("""namespace = "com.exemplo.app"""" in appGradle, template.id)
                assertTrue("""applicationId = "com.exemplo.app"""" in appGradle, template.id)
            }
            if (template.id != ProjectTemplates.CPP_NATIVE) {
                val manifest = File(dir, "app/src/main/AndroidManifest.xml")
                assertTrue(manifest.isFile, template.id)
                assertTrue(manifest.readText().contains("android.intent.action.MAIN"), template.id)
                assertTrue(manifest.readText().contains("android.intent.category.LAUNCHER"), template.id)
                assertTrue(manifest.readText().contains("com.exemplo.app.MainActivity"), template.id)
            }
            for (path in listOf(
                "mipmap-anydpi-v26/ic_launcher.xml", "mipmap-anydpi-v26/ic_launcher_round.xml",
                "drawable/ic_launcher_background.xml", "drawable/ic_launcher_foreground.xml",
            )) {
                val icon = File(dir, "res/$path")
                assertTrue(icon.isFile, "${template.id} missing $path")
                javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(icon)
            }
            File(dir, "app/src/main/AndroidManifest.xml").takeIf { it.isFile }?.let {
                assertTrue(it.readText().contains("android:icon=\"@mipmap/ic_launcher\""), template.id)
            }
            val sources = model.targets.single().sources
            val declared = sources.cpp + sources.java + sources.kotlin
            assertTrue(declared.isNotEmpty(), template.id)
            // Padroes glob precisam encontrar pelo menos um arquivo real.
            val onDisk = ProjectFiles.allTextFiles(dir).map { ProjectFiles.relativePath(dir, it) }
            assertTrue(onDisk.any { it.startsWith("src/") }, "${template.id}: $onDisk")
            if (template.languages.any { it.equals("C++", ignoreCase = true) || it.equals("C", ignoreCase = true) }) {
                val cmake = File(dir, "CMakeLists.txt")
                assertTrue(cmake.isFile, "${template.id} must include CMakeLists.txt")
                assertTrue(cmake.readText().contains("cmake_minimum_required"))
                assertTrue(cmake.readText().contains("file(GLOB_RECURSE APP_NATIVE_SOURCES CONFIGURE_DEPENDS"))
                assertTrue(File(dir, "src/native/include/amatch_native.h").isFile)
            }
        }
    }

    @Test
    fun `does not add fallback densities when a legacy project already has a custom icon`() {
        val dir = File(root, "LegacyCustom").apply { mkdirs() }
        val custom = File(dir, "res/mipmap-hdpi/ic_launcher.png")
        custom.parentFile.mkdirs()
        val customBytes = byteArrayOf(1, 2, 3, 4, 5)
        custom.writeBytes(customBytes)

        ProjectTemplates.ensureDefaultLauncherIcons(dir)

        assertTrue(custom.readBytes().contentEquals(customBytes))
        assertEquals(listOf(custom), File(dir, "res").walkTopDown().filter { it.isFile }.toList())
    }

    @Test
    fun `keeps an adaptive icon edited by the user`() {
        val dir = ProjectTemplates.create(ProjectTemplates.KOTLIN, "AdaptiveCustom", "com.exemplo.adaptive", root)
        val adaptive = File(dir, "res/mipmap-anydpi-v26/ic_launcher.xml")
        adaptive.parentFile.mkdirs()
        val customXml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/custom_background" />
    <foreground android:drawable="@drawable/custom_foreground" />
</adaptive-icon>
"""
        adaptive.writeText(customXml)

        ProjectTemplates.ensureDefaultLauncherIcons(dir)

        assertTrue(adaptive.isFile)
        assertEquals(customXml, adaptive.readText())
    }

    @Test
    fun `a png added by the user is not hidden by the generated adaptive icon`() {
        val dir = ProjectTemplates.create(ProjectTemplates.KOTLIN, "PngCustom", "com.exemplo.png", root)
        val png = File(dir, "res/mipmap-xxhdpi/ic_launcher.png").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(9, 9)) }
        ProjectTemplates.ensureDefaultLauncherIcons(dir)
        assertTrue(png.isFile)
        assertFalse(File(dir, "res/mipmap-anydpi-v26/ic_launcher.xml").exists())
    }

    @Test
    fun `selected min sdk is written to project configuration`() {
        val dir = ProjectTemplates.create(ProjectTemplates.CPP_NATIVE, "SdkChoice", "com.exemplo.sdk", root, minSdk = 33)
        val model = ProjectModelLoader.loadFromFile(File(dir, "amatch.project.yaml"))
        assertEquals(33, model.targets.single().minSdk)
    }

    @Test
    fun `persists minimum target and compile SDK independently`() {
        val dir = ProjectTemplates.create(
            ProjectTemplates.KOTLIN,
            "SdkMatrix",
            "com.exemplo.sdkmatrix",
            root,
            minSdk = 28,
            targetSdk = 32,
            compileSdk = AndroidSdkLevels.COMPILE_SDK,
        )
        val target = ProjectModelLoader.loadFromFile(File(dir, "amatch.project.yaml")).targets.single()
        assertEquals(28, target.minSdk)
        assertEquals(32, target.targetSdk)
        assertEquals(AndroidSdkLevels.COMPILE_SDK, target.compileSdk)
    }

    @Test
    fun `rejects target SDK outside min and compile SDK range`() {
        assertFailsWith<IllegalArgumentException> {
            ProjectTemplates.create(ProjectTemplates.JAVA, "TooLow", "com.exemplo.toolow", root, minSdk = 32, targetSdk = 31)
        }
        assertFailsWith<IllegalArgumentException> {
            ProjectTemplates.create(ProjectTemplates.JAVA, "TooHigh", "com.exemplo.toohigh", root, minSdk = 26, targetSdk = AndroidSdkLevels.COMPILE_SDK + 1)
        }
        assertFailsWith<IllegalArgumentException> {
            ProjectTemplates.create(ProjectTemplates.JAVA, "UnsupportedCompile", "com.exemplo.unsupported", root, compileSdk = AndroidSdkLevels.COMPILE_SDK + 1)
        }
    }

    @Test
    fun `jni function name matches the package so the native method is found`() {
        val dir = ProjectTemplates.create(ProjectTemplates.KOTLIN_CPP, "Jni", "com.meu_app.demo", root)
        val cpp = File(dir, "src/native/native-lib.cpp").readText()
        assertTrue("Java_com_meu_1app_demo_MainActivity_nativeGreeting" in cpp, cpp)
        assertTrue(File(dir, "src/kotlin/com/meu_app/demo/MainActivity.kt").exists())
    }

    @Test
    fun `mixed template wires kotlin to the java helper`() {
        val dir = ProjectTemplates.create(ProjectTemplates.KOTLIN_JAVA_CPP, "Mix", "com.exemplo.mix", root)
        assertTrue("Greeter.decorate(nativeGreeting())" in File(dir, "src/kotlin/com/exemplo/mix/MainActivity.kt").readText())
        assertTrue(File(dir, "src/java/com/exemplo/mix/Greeter.java").exists())
    }

    @Test
    fun `rejects invalid names, packages and duplicates and leaves nothing behind`() {
        assertFailsWith<IllegalArgumentException> { ProjectTemplates.create(ProjectTemplates.JAVA, "../ruim", "com.a.b", root) }
        assertFailsWith<IllegalArgumentException> { ProjectTemplates.create(ProjectTemplates.JAVA, "Ok", "com.new.app", root) }
        assertFailsWith<IllegalArgumentException> { ProjectTemplates.create(ProjectTemplates.JAVA, "Ok", "semponto", root) }
        assertFailsWith<IllegalArgumentException> { ProjectTemplates.create("nao-existe", "Ok", "com.a.b", root) }
        assertFalse(File(root, "Ok").exists())

        ProjectTemplates.create(ProjectTemplates.JAVA, "Ok", "com.a.b", root)
        assertFailsWith<IllegalArgumentException> { ProjectTemplates.create(ProjectTemplates.JAVA, "Ok", "com.a.b", root) }
    }

    @Test
    fun `suggested packages are valid`() {
        for (name in listOf("Meu-App", "HelloNative", "A", "x_y")) {
            assertTrue(ProjectNames.isValidPackage(ProjectNames.suggestPackage(name)), name)
        }
        assertEquals("com.amatch.meuapp", ProjectNames.suggestPackage("Meu-App"))
    }

    @Test
    fun `a name may have spaces and accents while folder and package stay plain`() {
        val root = java.nio.file.Files.createTempDirectory("nomes").toFile()
        try {
            ProjectTemplates.all.forEachIndexed { index, template ->
                val dir = ProjectTemplates.create(template.id, " AMATCH  Ação & $index ", "com.amatch.app$index", root)
                assertEquals("AMATCH-Acao-$index", dir.name)
                assertEquals("AMATCH Ação & $index", ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(dir)).name)
            }
            val number = ProjectTemplates.create(ProjectTemplates.KOTLIN, "2048", "com.amatch.jogo", root)
            assertEquals("2048", ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(number)).name)
        } finally {
            root.deleteRecursively()
        }
        assertEquals("com.amatch.amatchai", ProjectNames.suggestPackage("AMATCH AI"))
        assertTrue(ProjectNames.isValidProjectName("AMATCH AI"))
        listOf("", " ", "a\"b", "a/b", "../x", "a\nb", "a: b", "-a", "a ").forEach { assertTrue(!ProjectNames.isValidProjectName(it), it) }
    }
}
