package com.amatchstudio.code.buildengine

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KeystoreCryptoTest {
    @Test
    fun `creates a PKCS12 keystore and exposes signing material in process`() = withTempDir("amatch-keystore-create") { dir ->
        val file = dir.resolve("release.keystore")
        val result = KeystoreCrypto.create(
            destination = file,
            storePassword = "storepass123",
            alias = "upload",
            commonName = "AMATCH STUDIO CODE",
            organization = "amatch",
            country = "AO",
            validityYears = 25,
        )

        assertTrue(result.succeeded, result.message)
        assertTrue(Files.isRegularFile(file))
        assertTrue(Files.size(file) > 0L)

        val material = assertNotNull(
            KeystoreCrypto.signingMaterial(file, "storepass123", "upload"),
        )
        assertEquals("RSA", material.privateKey.algorithm)
        assertTrue(material.certificateChain.isNotEmpty())

        val certificate = assertNotNull(KeystoreCrypto.inspect(file, "storepass123", "upload"))
        assertTrue(certificate.subject.contains("AMATCH STUDIO CODE"))
        assertTrue(certificate.sha256.isNotBlank())
        assertTrue(certificate.validUntil > certificate.validFrom)
    }

    @Test
    fun `imports JKS and normalizes it without changing certificate identity`() = withTempDir("amatch-keystore-jks") { dir ->
        val originalP12 = dir.resolve("original.p12")
        val created = KeystoreCrypto.create(
            originalP12, "storepass123", "upload", "Example App", "Example Org", "AO",
        )
        assertTrue(created.succeeded, created.message)

        val sourceP12 = KeyStore.getInstance("PKCS12")
        Files.newInputStream(originalP12).use { sourceP12.load(it, "storepass123".toCharArray()) }

        val jksFile = dir.resolve("source.jks")
        val jks = KeyStore.getInstance("JKS")
        jks.load(null, null)
        jks.setKeyEntry(
            "upload",
            sourceP12.getKey("upload", "storepass123".toCharArray()),
            "keypass123".toCharArray(),
            sourceP12.getCertificateChain("upload"),
        )
        Files.newOutputStream(jksFile).use { jks.store(it, "storepass123".toCharArray()) }

        val sourceInfo = assertNotNull(
            KeystoreCrypto.inspect(jksFile, "storepass123", "upload", "keypass123"),
        )
        val destination = dir.resolve("normalized.p12")
        val imported = KeystoreCrypto.copyForSigning(
            source = jksFile,
            destination = destination,
            storePassword = "storepass123",
            alias = "upload",
            keyPassword = "keypass123",
        )
        assertTrue(imported.succeeded, imported.message)
        assertEquals("storepass123", imported.keyPassword)

        val normalized = assertNotNull(
            KeystoreCrypto.signingMaterial(destination, "storepass123", "upload"),
        )
        assertEquals("RSA", normalized.privateKey.algorithm)
        val importedInfo = assertNotNull(KeystoreCrypto.inspect(destination, "storepass123", "upload"))
        assertEquals(sourceInfo.sha256, importedInfo.sha256, "normalization must keep the same signing certificate")
        assertTrue(KeystoreCrypto.validate(destination, "storepass123").valid)
    }

    @Test
    fun `rejects wrong keystore and key passwords`() = withTempDir("amatch-keystore-passwords") { dir ->
        val p12 = dir.resolve("source.p12")
        val result = KeystoreCrypto.create(p12, "storepass123", "upload", "Password Test")
        assertTrue(result.succeeded, result.message)
        assertFalse(KeystoreCrypto.validate(p12, "wrongpass").valid)

        val jks = KeyStore.getInstance("JKS")
        val p12Store = KeyStore.getInstance("PKCS12")
        Files.newInputStream(p12).use { p12Store.load(it, "storepass123".toCharArray()) }
        jks.load(null, null)
        jks.setKeyEntry(
            "upload",
            p12Store.getKey("upload", "storepass123".toCharArray()),
            "keypass123".toCharArray(),
            p12Store.getCertificateChain("upload"),
        )
        val jksFile = dir.resolve("source.jks")
        Files.newOutputStream(jksFile).use { jks.store(it, "storepass123".toCharArray()) }

        assertFalse(KeystoreCrypto.validate(jksFile, "wrongpass", "keypass123").valid)
        assertFalse(KeystoreCrypto.validate(jksFile, "storepass123", "wrongpass").valid)
    }
}

/** Small test-only temporary directory helper. */
internal inline fun <T> withTempDir(prefix: String, block: (Path) -> T): T {
    val dir = Files.createTempDirectory(prefix)
    return try {
        block(dir)
    } finally {
        dir.toFile().deleteRecursively()
    }
}
