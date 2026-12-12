package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DebugKeystoreProvisionerTest {

    @Test
    fun createsUsablePkcs12KeystoreWithMatchingPrivateKeyAndCertificate() {
        val root = Files.createTempDirectory("qtcm-debug-keystore-test").toFile()
        try {
            val file = File(root, "debug.p12")
            DebugKeystoreProvisioner(file.absolutePath).ensureAvailable()

            assertTrue(file.isFile)
            assertTrue(file.length() > 0L)

            val keyStore = load(file)
            assertTrue(keyStore.isKeyEntry(DebugKeystoreDefaults.KEY_ALIAS))

            val privateKey = keyStore.getKey(
                DebugKeystoreDefaults.KEY_ALIAS,
                DebugKeystoreDefaults.KEY_PASSWORD.toCharArray(),
            ) as? PrivateKey
            val certificate = keyStore.getCertificate(DebugKeystoreDefaults.KEY_ALIAS) as? X509Certificate

            assertNotNull(privateKey)
            assertNotNull(certificate)
            assertEquals("RSA", privateKey.algorithm)
            assertEquals("RSA", certificate.publicKey.algorithm)
            certificate.checkValidity()

            val challenge = "Qt Creator Mobile debug keystore test".toByteArray(Charsets.UTF_8)
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(privateKey)
            signer.update(challenge)
            val signed = signer.sign()

            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(certificate.publicKey)
            verifier.update(challenge)
            assertTrue(verifier.verify(signed))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun replacesCorruptExistingKeystoreInsteadOfTrustingFilePresence() {
        val root = Files.createTempDirectory("qtcm-corrupt-keystore-test").toFile()
        try {
            val file = File(root, "debug.p12")
            file.writeText("not-a-valid-keystore")

            DebugKeystoreProvisioner(file.absolutePath).ensureAvailable()

            assertTrue(file.isFile)
            assertTrue(file.length() > 0L)
            val loaded = load(file)
            assertTrue(loaded.isKeyEntry(DebugKeystoreDefaults.KEY_ALIAS))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun load(file: File): KeyStore {
        val keyStore = KeyStore.getInstance("PKCS12")
        file.inputStream().use {
            keyStore.load(it, DebugKeystoreDefaults.STORE_PASSWORD.toCharArray())
        }
        return keyStore
    }
}
