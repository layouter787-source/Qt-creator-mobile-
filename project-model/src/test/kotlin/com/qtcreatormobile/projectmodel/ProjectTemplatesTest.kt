package com.qtcreatormobile.projectmodel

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
        root = Files.createTempDirectory("qtcm-templates-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `every template creates a project that the loader accepts and whose sources exist`() {
        for (template in ProjectTemplates.all) {
            val dir = ProjectTemplates.create(template.id, "Proj-${template.id}", "com.exemplo.app", root)
            val model = ProjectModelLoader.loadFromFile(File(dir, "qtcm.project.yaml"))
            assertEquals("Proj-${template.id}", model.name, template.id)
            assertEquals(36, model.targets.single().targetSdk, template.id)
            val sources = model.targets.single().sources
            val declared = sources.cpp + sources.java + sources.kotlin
            assertTrue(declared.isNotEmpty(), template.id)
            // Padroes glob precisam encontrar pelo menos um arquivo real.
            val onDisk = ProjectFiles.allTextFiles(dir).map { ProjectFiles.relativePath(dir, it) }
            assertTrue(onDisk.any { it.startsWith("src/") }, "${template.id}: $onDisk")
            assertTrue(File(dir, "res/mipmap-anydpi-v26/ic_launcher.xml").isFile, "Ícone launcher ausente: ${template.id}")
            assertTrue(File(dir, "res/drawable/qtcm_launcher_foreground.xml").isFile, "Foreground launcher ausente: ${template.id}")
        }
    }

    @Test
    fun `custom mipmap launcher icon replaces generated Android robot icon`() {
        val dir = ProjectTemplates.create(ProjectTemplates.KOTLIN, "CustomIcon", "com.exemplo.customicon", root)
        val custom = File(dir, "res/mipmap-hdpi/ic_launcher.png")
        custom.parentFile?.mkdirs()
        custom.writeBytes(byteArrayOf(1, 2, 3))
        ProjectTemplates.ensureLauncherResources(dir)
        assertTrue(custom.isFile)
        assertFalse(File(dir, "res/mipmap-anydpi-v26/ic_launcher.xml").exists())
    }

    @Test
    fun `persists selected minimum and target SDK in the generated project manifest`() {
        val dir = ProjectTemplates.create(
            ProjectTemplates.KOTLIN,
            "SelectedSdk",
            "com.exemplo.selectedsdk",
            root,
            minSdk = 28,
            targetSdk = 34,
        )
        val model = ProjectModelLoader.loadFromFile(File(dir, "qtcm.project.yaml"))
        val target = model.targets.single()
        assertEquals(28, target.minSdk)
        assertEquals(34, target.targetSdk)
        assertTrue(File(dir, "qtcm.project.yaml").readText().contains("targetSdk: 34"))
    }

    @Test
    fun `rejects unsupported and inverted SDK ranges`() {
        assertFailsWith<IllegalArgumentException> {
            ProjectTemplates.create(ProjectTemplates.KOTLIN, "TooHigh", "com.exemplo.toohigh", root, minSdk = 37)
        }
        assertFailsWith<IllegalArgumentException> {
            ProjectTemplates.create(ProjectTemplates.KOTLIN, "Inverted", "com.exemplo.inverted", root, minSdk = 29, targetSdk = 28)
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
        assertFailsWith<IllegalArgumentException> { ProjectTemplates.create(ProjectTemplates.JAVA, "1ruim", "com.a.b", root) }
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
        assertEquals("com.qtcm.meuapp", ProjectNames.suggestPackage("Meu-App"))
    }
}
