package com.qtcreatormobile.buildengine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Aapt2LinkExecutorTest {
    @Test
    fun `runs aapt2 link and reports success`() {
        val config = Aapt2Config("/t/aapt2", "/t/android.jar")
        val runner = FakeProcessRunner(ProcessResult(0, "linked", ""))
        val executor = Aapt2LinkExecutor(config, runner, File("."))

        val result = executor.link("Manifest.xml", "build/app.apk")

        assertTrue(result.succeeded)
        assertTrue(runner.lastCommand!!.contains("Manifest.xml"))
    }
}

class D8ExecutorTest {
    @Test
    fun `runs d8 and reports failure with stderr`() {
        val config = D8Config(
            javaPath = "/t/java",
            d8JarPath = "/t/d8.jar",
            androidJarPath = "/t/android.jar",
            minApi = 26,
        )
        val runner = FakeProcessRunner(ProcessResult(1, "", "d8: bad class file"))
        val executor = D8Executor(config, runner, File("."))

        val result = executor.dex(listOf("Main.class"), "build/dex")

        assertEquals(false, result.succeeded)
        assertTrue(result.log.contains("bad class file"))
    }
}

class ApkSignerExecutorTest {
    @Test
    fun `runs apksigner and reports success`() {
        val config = ApkSignerConfig(
            javaPath = "/t/java",
            apksignerJarPath = "/t/apksigner.jar",
            keystorePath = "/t/debug.keystore",
            keystorePassword = "android",
            keyAlias = "androiddebugkey",
            keyPassword = "android",
        )
        val runner = FakeProcessRunner(ProcessResult(0, "signed", ""))
        val executor = ApkSignerExecutor(config, runner, File("."))

        val result = executor.sign("build/app.apk")

        assertTrue(result.succeeded)
        assertTrue(runner.lastCommand!!.contains("build/app.apk"))
    }
}
