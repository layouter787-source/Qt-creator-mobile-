package com.amatchstudio.code.buildengine

import com.android.apksig.ApkVerifier
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Aapt2LinkExecutorTest {
    @Test
    fun `runs aapt2 link and reports success`() {
        val config = Aapt2Config("/t/aapt2", "/t/android.jar")
        val runner = object : ProcessRunner {
            var lastCommand: List<String>? = null

            override fun run(command: List<String>, workingDir: File): ProcessResult {
                lastCommand = command
                val outputIndex = command.indexOf("-o")
                check(outputIndex >= 0 && outputIndex + 1 < command.size) {
                    "AAPT2 command must declare its output path."
                }
                val output = File(command[outputIndex + 1])
                output.parentFile?.mkdirs()
                output.writeBytes(byteArrayOf(0x41, 0x50, 0x4b))
                return ProcessResult(0, "linked", "")
            }
        }
        val executor = Aapt2LinkExecutor(config, runner, java.nio.file.Files.createTempDirectory("aapt2").toFile())

        val result = executor.link("Manifest.xml", "build/app.apk")

        assertTrue(result.succeeded, result.log)
        assertTrue(runner.lastCommand!!.contains("Manifest.xml"))
    }
}

class D8ExecutorTest {
    @Test
    fun `runs d8 and reports failure with stderr`() {
        val config = D8Config(javaPath = "/t/java", d8JarPath = "/t/d8.jar")
        val runner = FakeProcessRunner(ProcessResult(1, "", "d8: bad class file"))
        val executor = D8Executor(config, runner, File("."))

        val result = executor.dex(listOf("Main.class"), "build/dex")

        assertEquals(false, result.succeeded)
        assertTrue(result.log.contains("bad class file"))
    }
}

class InProcessSigningTest {

    private lateinit var tempDir: File

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("amatch-signing-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun config(keystore: File, minSdk: Int = 26) = ApkSignerConfig(
        javaPath = "/nao/usado/java",
        apksignerJarPath = "/nao/usado/apksigner.jar",
        keystorePath = keystore.absolutePath,
        keystorePassword = DebugKeystoreDefaults.STORE_PASSWORD,
        keyAlias = DebugKeystoreDefaults.KEY_ALIAS,
        keyPassword = DebugKeystoreDefaults.KEY_PASSWORD,
        minSdkVersion = minSdk,
    )

    /**
     * Creates a real APK-like signing fixture with the compiled binary manifest
     * from the app's successful Android build. Zlib/Base64 keeps the resource small
     * and lets JVM tests run without Android SDK/aapt2.
     */
    private fun unsignedApk(): File {
        val encoded = requireNotNull(
            javaClass.getResourceAsStream("/fixtures/AndroidManifest.xml.zlib.b64")
        ) { "Fixture AndroidManifest.xml binario não encontrada." }
            .bufferedReader(Charsets.US_ASCII).use { it.readText() }
        val compressed = Base64.getMimeDecoder().decode(encoded)
        val manifest = InflaterInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() }

        val apk = File(tempDir, "app.apk")
        ZipOutputStream(apk.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write(manifest)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(ByteArray(32) { it.toByte() })
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("res/raw/a.txt"))
            zip.write("x".toByteArray())
            zip.closeEntry()
        }
        return apk
    }

    @Test
    fun `gera keystore de debug em Java quando ele nao existe`() {
        val keystore = File(tempDir, "debug.keystore")
        DebugKeystoreProvisioner(keystore.absolutePath).ensureAvailable()
        assertTrue(keystore.isFile && keystore.length() > 0L)
    }

    @Test
    fun `nao regenera um keystore de debug valido`() {
        val keystore = File(tempDir, "debug.keystore")
        val provisioner = DebugKeystoreProvisioner(keystore.absolutePath)
        provisioner.ensureAvailable()
        val firstBytes = keystore.readBytes()
        provisioner.ensureAvailable()
        assertTrue(firstBytes.contentEquals(keystore.readBytes()))
    }

    @Test
    fun `substitui keystore invalido deixado por versao antiga`() {
        val keystore = File(tempDir, "debug.keystore").apply { writeText("lixo") }
        DebugKeystoreProvisioner(keystore.absolutePath).ensureAvailable()
        // Agora precisa abrir como keystore valido, o que o assinador exige.
        val result = ApkSignerExecutor(config(keystore), FakeProcessRunner(ProcessResult(0, "", "")), tempDir).sign(unsignedApk().absolutePath)
        assertTrue(result.succeeded, result.log)
    }

    @Test
    fun `assina o APK em processo e a assinatura verifica`() {
        val keystore = File(tempDir, "debug.keystore")
        DebugKeystoreProvisioner(keystore.absolutePath).ensureAvailable()
        val apk = unsignedApk()
        val runner = FakeProcessRunner(ProcessResult(1, "", "não deve ser chamado"))

        val result = ApkSignerExecutor(config(keystore), runner, tempDir).sign(apk.absolutePath)

        assertTrue(result.succeeded, result.log)
        assertEquals(null, runner.lastCommand, "a assinatura não pode iniciar processo externo")
        val verification = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(26).build().verify()
        assertTrue(verification.isVerified, verification.errors.joinToString())
        assertFalse(File(tempDir, "app.signed.tmp.apk").exists())
    }

    @Test
    fun `assina com keystore de release criado em processo Java`() {
        val keystore = File(tempDir, "release.keystore")
        val created = KeystoreCrypto.create(
            keystore.toPath(),
            storePassword = "releasepass123",
            alias = "releaseKey",
            commonName = "AMATCH STUDIO CODE Release",
            organization = "amatch",
            country = "AO",
        )
        assertTrue(created.succeeded, created.message)

        val apk = unsignedApk()
        val releaseConfig = ApkSignerConfig(
            javaPath = "/nao/usado/java",
            apksignerJarPath = "/nao/usado/apksigner.jar",
            keystorePath = keystore.absolutePath,
            keystorePassword = "releasepass123",
            keyAlias = "releaseKey",
            keyPassword = "releasepass123",
            minSdkVersion = 26,
        )
        val result = ApkSignerExecutor(
            releaseConfig,
            FakeProcessRunner(ProcessResult(1, "", "não deve iniciar subprocesso")),
            tempDir,
        ).sign(apk.absolutePath)

        assertTrue(result.succeeded, result.log)
        val verification = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(26).build().verify()
        assertTrue(verification.isVerified, verification.errors.joinToString())
    }

    @Test
    fun `falha sem excecao quando o keystore nao existe`() {
        val apk = unsignedApk()
        val result = ApkSignerExecutor(config(File(tempDir, "nao-existe.keystore")), FakeProcessRunner(ProcessResult(0, "", "")), tempDir)
            .sign(apk.absolutePath)
        assertFalse(result.succeeded)
        assertTrue(result.log.contains("Keystore"))
    }

    @Test
    fun `falha sem excecao quando o APK nao existe`() {
        val keystore = File(tempDir, "debug.keystore")
        DebugKeystoreProvisioner(keystore.absolutePath).ensureAvailable()
        val result = ApkSignerExecutor(config(keystore), FakeProcessRunner(ProcessResult(0, "", "")), tempDir)
            .sign(File(tempDir, "nao-existe.apk").absolutePath)
        assertFalse(result.succeeded)
    }
}
