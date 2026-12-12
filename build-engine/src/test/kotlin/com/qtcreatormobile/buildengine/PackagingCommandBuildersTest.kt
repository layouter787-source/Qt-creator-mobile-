package com.qtcreatormobile.buildengine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Aapt2LinkCommandBuilderTest {
    @Test
    fun `builds an aapt2 link command referencing the manifest and android jar`() {
        val config = Aapt2Config(aapt2Path = "/toolchain/packaging/bin/aapt2", androidJarPath = "/toolchain/packaging/android.jar")

        val command = Aapt2LinkCommandBuilder.build("app/AndroidManifest.xml", "build/app/output/app.apk", config)

        assertEquals("link", command[1])
        assertEquals("/toolchain/packaging/android.jar", command[command.indexOf("-I") + 1])
        assertEquals("app/AndroidManifest.xml", command[command.indexOf("--manifest") + 1])
        assertEquals("build/app/output/app.apk", command[command.indexOf("-o") + 1])
        assertEquals("26", command[command.indexOf("--min-sdk-version") + 1])
        assertEquals("36", command[command.indexOf("--target-sdk-version") + 1])
    }

    @Test
    fun `aapt2 compile command scans the resource tree into a flat output directory`() {
        val command = Aapt2CompileCommandBuilder.build("/tools/aapt2", "app/res", "build/compiled-resources")
        assertEquals(listOf("/tools/aapt2", "compile", "--dir", "app/res", "-o", "build/compiled-resources"), command)
    }

    @Test
    fun `aapt2 link includes all compiled flat resources`() {
        val config = Aapt2Config("/tools/aapt2", "/sdk/android.jar")
        val command = Aapt2LinkCommandBuilder.build(
            "AndroidManifest.xml",
            "output.apk",
            config,
            listOf("compiled/drawable_icon.flat", "compiled/values_values.arsc.flat"),
        )
        assertEquals(2, command.windowed(2).count { it[0] == "-R" })
        assertTrue(command.contains("compiled/drawable_icon.flat"))
        assertTrue(command.contains("compiled/values_values.arsc.flat"))
    }
}

class D8CommandBuilderTest {
    @Test
    fun `builds a d8 command invoked through java -cp with the D8 main class`() {
        val config = D8Config(
            javaPath = "/toolchain/java/bin/java",
            d8JarPath = "/toolchain/packaging/lib/d8.jar",
            androidJarPath = "/sdk/platforms/android-36/android.jar",
            minApi = 29,
        )
        val classFiles = listOf("build/app/classes/Main.class", "build/app/classes/Util.class")

        val command = D8CommandBuilder.build(classFiles, "build/app/dex", config)

        assertEquals("/toolchain/java/bin/java", command[0])
        assertEquals("-cp", command[1])
        assertEquals("/toolchain/packaging/lib/d8.jar", command[2])
        assertEquals("com.android.tools.r8.D8", command[3])
        assertEquals("29", command[command.indexOf("--min-api") + 1])
        assertEquals(
            "/sdk/platforms/android-36/android.jar",
            command[command.indexOf("--lib") + 1],
        )
        assertEquals("build/app/dex", command[command.indexOf("--output") + 1])
        assertTrue(command.containsAll(classFiles))
    }

    @Test
    fun `rejects an empty class file list`() {
        val config = D8Config(
            javaPath = "/toolchain/java/bin/java",
            d8JarPath = "/toolchain/packaging/lib/d8.jar",
            androidJarPath = "/sdk/platforms/android-36/android.jar",
            minApi = 26,
        )
        assertFailsWith<IllegalArgumentException> { D8CommandBuilder.build(emptyList(), "build/app/dex", config) }
    }
}

class ApkSignerCommandBuilderTest {
    @Test
    fun `builds an apksigner sign command invoked through java -jar`() {
        val config = ApkSignerConfig(
            javaPath = "/toolchain/java/bin/java",
            apksignerJarPath = "/toolchain/packaging/lib/apksigner.jar",
            keystorePath = "/data/app/debug.keystore",
            keystorePassword = "android",
            keyAlias = "androiddebugkey",
            keyPassword = "android",
        )

        val command = ApkSignerCommandBuilder.build("build/app/output/app.apk", config)

        assertEquals("/toolchain/java/bin/java", command[0])
        assertEquals("-jar", command[1])
        assertEquals("/toolchain/packaging/lib/apksigner.jar", command[2])
        assertEquals("sign", command[3])
        assertEquals("/data/app/debug.keystore", command[command.indexOf("--ks") + 1])
        assertEquals("pass:android", command[command.indexOf("--ks-pass") + 1])
        assertEquals("androiddebugkey", command[command.indexOf("--ks-key-alias") + 1])
        assertEquals("build/app/output/app.apk", command.last())
    }
}
