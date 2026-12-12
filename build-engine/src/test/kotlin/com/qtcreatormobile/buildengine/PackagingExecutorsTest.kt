package com.qtcreatormobile.buildengine

import com.android.apksig.ApkVerifier
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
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
    fun `signs and verifies a ZIP APK in process without starting the external JVM`() {
        val root = kotlin.io.path.createTempDirectory("qtcm-apksig-test").toFile()
        try {
            val password = "test-password"
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val now = Date()
            val subject = X500Name("CN=Qt Creator Mobile Test")
            val certHolder = JcaX509v3CertificateBuilder(
                subject,
                BigInteger.ONE,
                Date(now.time - 60_000),
                Date(now.time + 86_400_000),
                subject,
                keyPair.public,
            )
            val certificate = JcaX509CertificateConverter().getCertificate(
                certHolder.build(JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private))
            )
            val keyStore = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("test-key", keyPair.private, password.toCharArray(), arrayOf(certificate))
            }
            val keyStoreFile = File(root, "test.p12")
            keyStoreFile.outputStream().use { keyStore.store(it, password.toCharArray()) }

            val apk = File(root, "unsigned.apk")
            ZipOutputStream(apk.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write("<manifest package=\"com.example.test\"/>".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(byteArrayOf(0x64, 0x65, 0x78, 0x0A))
                zip.closeEntry()
            }

            val runner = FakeProcessRunner(ProcessResult(0, "external signer should not run", ""))
            val config = ApkSignerConfig(
                javaPath = "/unused/java",
                apksignerJarPath = "/unused/apksigner.jar",
                keystorePath = keyStoreFile.absolutePath,
                keystorePassword = password,
                keyAlias = "test-key",
                keyPassword = password,
                keystoreType = "PKCS12",
                minSdkVersion = 26,
            )
            val result = ApkSignerExecutor(config, runner, root).sign(apk.absolutePath)

            assertTrue(result.succeeded, result.log)
            assertTrue(apk.length() > 0L)
            assertEquals(null, runner.lastCommand)
            assertTrue(ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(26).build().verify().isVerified)
        } finally {
            root.deleteRecursively()
        }
    }
}
