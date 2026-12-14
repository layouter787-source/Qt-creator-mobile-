package com.qtcreatormobile.projectmodel

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GradleAndroidProjectImporterTest {
    @Test
    fun `imports conventional Android app with Java library and Maven dependency`() {
        val root = Files.createTempDirectory("qtcm-gradle-import").toFile()
        try {
            File(root, "settings.gradle.kts").writeText(
                """
                rootProject.name = "Sample Store"
                include(":app", ":core")
                """.trimIndent()
            )
            File(root, "app/src/main/kotlin/com/example/MainActivity.kt").apply {
                parentFile.mkdirs()
                writeText("package com.example\nclass MainActivity")
            }
            File(root, "app/build.gradle.kts").apply {
                parentFile.mkdirs()
                writeText(
                    """
                    plugins { id("com.android.application") }
                    android {
                        namespace = "com.example"
                        compileSdk = 34
                        defaultConfig {
                            applicationId = "com.example"
                            minSdk = 26
                            targetSdk = 34
                        }
                    }
                    dependencies {
                        implementation(project(":core"))
                        implementation("androidx.core:core-ktx:1.15.0")
                        implementation(files("libs/local-helper.jar"))
                    }
                    """.trimIndent()
                )
            }
            File(root, "app/libs/local-helper.jar").apply {
                parentFile.mkdirs()
                writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
            }
            File(root, "core/build.gradle.kts").apply {
                parentFile.mkdirs()
                writeText("""plugins { id("java-library") }""")
            }
            File(root, "core/src/main/java/com/example/Core.java").apply {
                parentFile.mkdirs()
                writeText("package com.example; public class Core {}")
            }

            val report = GradleAndroidProjectImporter.importInto(root)
            val workspace = BuildWorkspaceLoader.loadFromFile(File(root, BuildWorkspaceLoader.FILE_NAME))
            val model = ProjectModelLoader.loadFromFile(File(root, "qtcm.project.yaml"))

            assertEquals("Sample Store", report.projectName)
            assertEquals(2, report.modules)
            assertEquals(3, report.dependencies)
            assertEquals(listOf("app", "core"), workspace.modules.map { it.id })
            assertEquals(BuildDependencyKind.PROJECT, workspace.modules.first().dependencies.first().kind)
            assertTrue(workspace.modules.first().dependencies.any { it.notation == "libs/local-helper.jar" })
            assertEquals("com.example", model.packageName)
            assertEquals(listOf(Language.KOTLIN), model.languages)
            assertTrue(report.warnings.any { it.contains("não são executados") })
            assertTrue(File(root, "app/build.gradle.kts").isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rejects unsupported custom source sets without writing QTCM manifests`() {
        val root = Files.createTempDirectory("qtcm-gradle-unsupported").toFile()
        try {
            File(root, "settings.gradle").writeText("""include(":app")""")
            File(root, "app/build.gradle").apply {
                parentFile.mkdirs()
                writeText(
                    """
                    plugins { id("com.android.application") }
                    android {
                        namespace = "com.example"
                        compileSdk = 34
                        sourceSets { main { java.srcDirs("generated") } }
                        defaultConfig { applicationId = "com.example"; minSdk = 26 }
                    }
                    """.trimIndent()
                )
            }
            assertFailsWith<ProjectModelException> { GradleAndroidProjectImporter.importInto(root) }
            assertTrue(!File(root, "qtcm.project.yaml").exists())
            assertTrue(!File(root, BuildWorkspaceLoader.FILE_NAME).exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
