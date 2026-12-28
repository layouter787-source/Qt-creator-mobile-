package com.amatchstudio.code.buildengine

import java.io.File
import java.security.KeyStore
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppBundleTest {
    private fun zip(file: File, vararg entries: String) = file.also {
        ZipOutputStream(it.outputStream()).use { out -> entries.forEach { name -> out.putNextEntry(ZipEntry(name)); out.write("conteúdo de $name".toByteArray()); out.closeEntry() } }
    }

    private fun bundle(dir: File): File {
        val apk = zip(
            File(dir, "app.apk"), "AndroidManifest.xml", "resources.arsc", "res/a.xml", "classes.dex", "classes2.dex", "assets/x/y.txt", "kotlin/k.kotlin_builtins",
            "lib/arm64-v8a/libapp.so", "lib/arm64-v8a/libaar.so", "lib/x86/libaar.so", "META-INF/CERT.SF", "META-INF/CERT.RSA", "META-INF/MANIFEST.MF", "META-INF/services/s",
        )
        val proto = zip(File(dir, "proto.apk"), "AndroidManifest.xml", "resources.pb", "res/a.xml", "classes.dex")
        return File(dir, "app.aab").also { assertEquals(AppBundle.Architectures(setOf("arm64-v8a"), setOf("x86")), AppBundle.assemble(apk, proto, it)) }
    }

    private fun config(dir: File): ApkSignerConfig {
        val key = File(dir, "k.keystore")
        assertTrue(KeystoreCrypto.create(key.toPath(), "senha-1", "upload", "Teste").succeeded)
        return ApkSignerConfig("", "", key.path, "senha-1", "upload", "senha-1")
    }

    @Test
    fun `an APK becomes a bundle with every file in the place the Play Store expects`() = withTempDir("aab") { path ->
        ZipFile(bundle(path.toFile())).use { zip ->
            assertEquals(
                setOf(
                    "BundleConfig.pb", "base/manifest/AndroidManifest.xml", "base/resources.pb", "base/res/a.xml", "base/dex/classes.dex", "base/dex/classes2.dex",
                    "base/assets/x/y.txt", "base/root/kotlin/k.kotlin_builtins", "base/root/META-INF/services/s",
                    "base/lib/arm64-v8a/libapp.so", "base/lib/arm64-v8a/libaar.so", "base/native.pb",
                ),
                zip.entries().asSequence().map { it.name }.toSet(),
            )
            fun bytes(name: String) = zip.getInputStream(zip.getEntry(name)).readBytes()
            assertContentEquals(byteArrayOf(10, 8, 18, 6) + AppBundle.BUNDLETOOL_VERSION.toByteArray(), bytes("BundleConfig.pb"))
            assertContentEquals(byteArrayOf(10, 21, 10, 13) + "lib/arm64-v8a".toByteArray() + byteArrayOf(18, 4, 10, 2, 8, 3), bytes("base/native.pb"))
        }
    }

    @Test
    fun `the signature covers every file and a changed byte is caught`() = withTempDir("aab") { path ->
        val dir = path.toFile()
        val config = config(dir)
        val bundle = bundle(dir)
        val signed = AppBundle.sign(bundle, config)
        assertTrue(signed.succeeded, signed.log)
        val certificate = assertNotNull(KeystoreCrypto.signingMaterial(File(config.keystorePath).toPath(), "senha-1", "upload")).certificateChain.first().encoded
        AppBundle.verify(bundle, certificate)
        JarFile(bundle).use { assertTrue(it.manifest.entries.values.all { a -> a.getValue("SHA-256-Digest") != null }) }

        val altered = File(dir, "altered.aab")
        ZipFile(bundle).use { zip ->
            ZipOutputStream(altered.outputStream()).use { out ->
                zip.entries().asSequence().forEach { entry ->
                    out.putNextEntry(ZipEntry(entry.name))
                    out.write(zip.getInputStream(entry).readBytes().also { if (entry.name.endsWith("classes.dex")) it[0]++ })
                    out.closeEntry()
                }
            }
        }
        assertFails { AppBundle.verify(altered, certificate) }
        assertTrue(!AppBundle.sign(bundle, config.copy(keystorePassword = "errada", keyPassword = "errada")).succeeded)
    }

    @Test
    fun `the certificate leaves as PEM and a wrong password says so`() = withTempDir("aab") { path ->
        val key = File(config(path.toFile()).keystorePath).toPath()
        val pem = assertNotNull(KeystoreCrypto.certificatePem(key, "senha-1", "upload"))
        val read = java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream())
        assertContentEquals(assertNotNull(KeystoreCrypto.signingMaterial(key, "senha-1", "upload")).certificateChain.first().encoded, read.encoded)
        assertEquals("A senha do keystore está errada.", KeystoreCrypto.validate(key, "outra-1").error)
    }

    @Test
    fun `a JKS opens with the keys the given password unlocks`() = withTempDir("aab") { path ->
        val source = File(config(path.toFile()).keystorePath).toPath()
        val material = assertNotNull(KeystoreCrypto.signingMaterial(source, "senha-1", "upload"))
        val jks = File(path.toFile(), "two.jks")
        KeyStore.getInstance("JKS").apply {
            load(null, null)
            setKeyEntry("a", material.privateKey, "chave-a".toCharArray(), material.certificateChain.toTypedArray())
            setKeyEntry("b", material.privateKey, "chave-b".toCharArray(), material.certificateChain.toTypedArray())
            jks.outputStream().use { store(it, "senha-1".toCharArray()) }
        }
        assertEquals(listOf("b"), KeystoreCrypto.validate(jks.toPath(), "senha-1", "chave-b").aliases)
        assertTrue(!KeystoreCrypto.validate(jks.toPath(), "senha-1", "chave-c").valid)
    }

    @Test
    fun `an imported key keeps the whole certificate chain`() = withTempDir("aab") { path ->
        val dir = path.toFile()
        val caFile = File(dir, "ca.keystore").toPath()
        assertTrue(KeystoreCrypto.create(caFile, "senha-1", "ca", "Autoridade").succeeded)
        val ca = assertNotNull(KeystoreCrypto.signingMaterial(caFile, "senha-1", "ca"))
        val pair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val issued = org.bouncycastle.cert.jcajce.JcaX509CertificateConverter().getCertificate(
            org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder(
                ca.certificateChain.first(), java.math.BigInteger.TEN, java.util.Date(now - 1000), java.util.Date(now + 86_400_000),
                javax.security.auth.x500.X500Principal("CN=Empresa"), pair.public,
            ).build(org.bouncycastle.operator.jcajce.JcaContentSignerBuilder("SHA256withRSA").build(ca.privateKey)),
        )
        val jks = File(dir, "chain.jks")
        KeyStore.getInstance("JKS").apply {
            load(null, null)
            setKeyEntry("empresa", pair.private, "chave-1".toCharArray(), arrayOf(issued, ca.certificateChain.first()))
            jks.outputStream().use { store(it, "senha-1".toCharArray()) }
        }
        val copy = File(dir, "copy.p12").toPath()
        val result = KeystoreCrypto.copyForSigning(jks.toPath(), copy, "senha-1", "empresa", "chave-1")
        assertTrue(result.succeeded, result.message)
        assertEquals(listOf(issued, ca.certificateChain.first()), assertNotNull(KeystoreCrypto.signingMaterial(copy, "senha-1", "empresa")).certificateChain)
    }

    @Test
    fun `an old Android BKS keystore opens`() = withTempDir("aab") { path ->
        val source = File(config(path.toFile()).keystorePath).toPath()
        val material = assertNotNull(KeystoreCrypto.signingMaterial(source, "senha-1", "upload"))
        val bks = File(path.toFile(), "old.bks")
        KeyStore.getInstance("BKS", org.bouncycastle.jce.provider.BouncyCastleProvider()).apply {
            load(null, null)
            setKeyEntry("upload", material.privateKey, "senha-1".toCharArray(), material.certificateChain.toTypedArray())
            bks.outputStream().use { store(it, "senha-1".toCharArray()) }
        }
        assertEquals(listOf("upload"), KeystoreCrypto.validate(bks.toPath(), "senha-1").aliases)
    }

    /** Verificação com ferramentas reais: `AAB_APK`, `AAB_AAPT2` e `AAB_OUT` dizem onde estão. */
    @Test
    fun `a real APK converts when the tools are available`() {
        val apk = System.getenv("AAB_APK")?.let(::File) ?: return
        val out = File(System.getenv("AAB_OUT"))
        val proto = File(out.path + ".proto")
        assertEquals(0, ProcessBuilder(AppBundle.convertCommand(System.getenv("AAB_AAPT2"), apk, proto)).inheritIO().start().waitFor())
        println(AppBundle.assemble(apk, proto, out))
        proto.delete()
        val key = File(out.path + ".keystore").also { it.delete() }
        assertTrue(KeystoreCrypto.create(key.toPath(), "senha-1", "upload", "Teste").succeeded)
        val signed = AppBundle.sign(out, ApkSignerConfig("", "", key.path, "senha-1", "upload", "senha-1"))
        assertTrue(signed.succeeded, signed.log)
    }
}
