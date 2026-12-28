package com.amatchstudio.code.projectmodel

import java.io.File

/**
 * Writes a conventional Android Gradle project alongside the AMATCH STUDIO CODE project model.
 * The on-device builder continues to use amatch.project.yaml; Gradle files provide Android Studio interoperability.
 */
internal object GradleAndroidProject {
    private const val AGP_VERSION = "9.5.3"
    private const val GRADLE_VERSION = "9.9.4"

    fun write(
        root: File, name: String, packageName: String, minSdk: Int, targetSdk: Int, compileSdk: Int,
        hasKotlin: Boolean, hasJava: Boolean, hasNative: Boolean, nativeActivity: Boolean,
        hasCompose: Boolean = false,
    ) {
        val appName = xml(name)
        val nativeBlock = if (hasNative) """
            externalNativeBuild {
                cmake {
                    path = file("../CMakeLists.txt")
                    version = "3.22.1"
                }
            }
        """.trimIndent() else ""
        val activity = if (nativeActivity) """
            <activity
                android:name="android.app.NativeActivity"
                android:exported="true"
                android:icon="@mipmap/ic_launcher"
                android:label="$appName"
                android:roundIcon="@mipmap/ic_launcher_round"
                android:configChanges="orientation|keyboardHidden|screenSize">
                <meta-data android:name="android.app.lib_name" android:value="app" />
                <intent-filter>
                    <action android:name="android.intent.action.MAIN" />
                    <category android:name="android.intent.category.LAUNCHER" />
                </intent-filter>
            </activity>
        """.trimIndent() else """
            <activity android:name="$packageName.MainActivity" android:exported="true" android:label="$appName">
                <intent-filter>
                    <action android:name="android.intent.action.MAIN" />
                    <category android:name="android.intent.category.LAUNCHER" />
                </intent-filter>
            </activity>
        """.trimIndent()

        root.put("settings.gradle.kts", """
            pluginManagement {
                repositories { google(); mavenCentral(); gradlePluginPortal() }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories { google(); mavenCentral() }
            }
            rootProject.name = "${kotlinString(name)}"
            include(":app")
        """.trimIndent() + "\n")

        root.put("build.gradle.kts", buildString {
            if (hasCompose) {
                // O plugin do Compose tem de ser da mesma versão que o Kotlin usado pelo AGP.
                appendLine("buildscript {")
                appendLine("    dependencies { classpath(\"org.jetbrains.kotlin:kotlin-gradle-plugin:${KotlinVersions.KOTLIN}\") }")
                appendLine("}")
                appendLine()
            }
            appendLine("plugins {")
            appendLine("    alias(libs.plugins.android.application) apply false")
            if (hasCompose) appendLine("    alias(libs.plugins.kotlin.compose) apply false")
            appendLine("}")
        })

        root.put("gradle.properties", """
            org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
            org.gradle.parallel=true
            org.gradle.caching=true
            org.gradle.configuration-cache=true
            android.useAndroidX=true
            android.nonTransitiveRClass=true
            kotlin.incremental=true
            kotlin.code.style=official
        """.trimIndent() + "\n")

        root.put("gradle/libs.versions.toml", buildString {
            appendLine("[versions]")
            appendLine("agp = \"$AGP_VERSION\"")
            if (hasCompose) appendLine("kotlin = \"${KotlinVersions.KOTLIN}\"")
            appendLine()
            appendLine("[plugins]")
            appendLine("android-application = { id = \"com.android.application\", version.ref = \"agp\" }")
            if (hasCompose) appendLine("kotlin-compose = { id = \"org.jetbrains.kotlin.plugin.compose\", version.ref = \"kotlin\" }")
        })

        root.put("app/build.gradle.kts", buildString {
            appendLine("plugins {")
            appendLine("    alias(libs.plugins.android.application)")
            if (hasCompose) appendLine("    alias(libs.plugins.kotlin.compose)")
            appendLine("}")
            appendLine()
            appendLine("android {")
            appendLine("    namespace = \"$packageName\"")
            appendLine("    compileSdk = $compileSdk")
            appendLine("    defaultConfig {")
            appendLine("        applicationId = \"$packageName\"")
            appendLine("        minSdk = $minSdk")
            appendLine("        targetSdk = $targetSdk")
            appendLine("        versionCode = 1")
            appendLine("        versionName = \"1.0\"")
            appendLine("    }")
            if (hasJava || hasKotlin) {
                appendLine("    compileOptions {")
                appendLine("        sourceCompatibility = JavaVersion.VERSION_17")
                appendLine("        targetCompatibility = JavaVersion.VERSION_17")
                appendLine("    }")
            }
            appendLine("    sourceSets {")
            appendLine("        getByName(\"main\") {")
            appendLine("            manifest.srcFile(\"src/main/AndroidManifest.xml\")")
            appendLine("            java.srcDirs(\"../src/java\")")
            if (hasKotlin) appendLine("            kotlin.srcDirs(\"../src/kotlin\")")
            appendLine("            res.srcDirs(\"../res\")")
            appendLine("        }")
            appendLine("    }")
            if (hasNative) appendLine(nativeBlock.prependIndent("    "))
            appendLine("}")
            if (hasKotlin) {
                appendLine()
                appendLine("kotlin {")
                appendLine("    compilerOptions {")
                appendLine("        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)")
                appendLine("    }")
                appendLine("}")
            }
            appendLine()
            appendLine("dependencies {")
            if (hasCompose) {
                appendLine("    implementation(\"androidx.activity:activity-compose:${KotlinVersions.ACTIVITY}\")")
                appendLine("    implementation(\"androidx.compose.ui:ui:${KotlinVersions.COMPOSE}\")")
                appendLine("    implementation(\"androidx.compose.material3:material3:${KotlinVersions.MATERIAL3}\")")
            } else {
                appendLine("    // Add AndroidX or third-party libraries here.")
            }
            appendLine("}")
        })

        root.put("app/src/main/AndroidManifest.xml", """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application
                    android:allowBackup="true"
                    android:icon="@mipmap/ic_launcher"
                    android:label="$appName"
                    android:roundIcon="@mipmap/ic_launcher_round"
                    android:supportsRtl="true"
                    android:theme="@android:style/Theme.Material.Light.NoActionBar">
            ${activity.prependIndent("            ")}
                </application>
            </manifest>
        """.trimIndent() + "\n")

        root.put("gradle/wrapper/gradle-wrapper.properties", """
            distributionBase=GRADLE_USER_HOME
            distributionPath=wrapper/dists
            distributionUrl=https\\://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip
            networkTimeout=10000
            validateDistributionUrl=true
            zipStoreBase=GRADLE_USER_HOME
            zipStorePath=wrapper/dists
        """.trimIndent() + "\n")

        root.put(".gitignore", ".gradle/\n.idea/\n**/build/\nlocal.properties\n*.iml\n")
        root.put("README-ANDROID-STUDIO.md", """
            # $name — Android Studio / Gradle

            This directory contains a standard Gradle Android application module (`:app`).
            AMATCH STUDIO CODE's on-device builder still uses `amatch.project.yaml`; these Gradle
            files provide an interoperable project definition for Android Studio.
            AGP $AGP_VERSION supplies built-in Kotlin support; do not apply `org.jetbrains.kotlin.android`
            to this project. Java compilation targets JDK 17.

            Generate the Gradle wrapper scripts and JAR with an installed Gradle $GRADLE_VERSION:

            ```sh
            gradle wrapper --gradle-version $GRADLE_VERSION
            ```

            Android SDK platform $compileSdk and CMake 3.22.1 are required for configured targets.
        """.trimIndent() + "\n")
    }

    private fun File.put(relative: String, content: String) {
        val output = File(this, relative)
        output.parentFile?.mkdirs()
        output.writeText(content)
    }

    private fun xml(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private fun kotlinString(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
}
