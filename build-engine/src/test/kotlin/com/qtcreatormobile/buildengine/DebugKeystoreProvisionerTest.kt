package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.MessageDigest
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test
    fun reusesAnAlreadyValidKeystoreWithoutChangingItsBytes() {
        val root = Files.createTempDirectory("qtcm-keystore-reuse-test").toFile()
        try {
            val file = File(root, "debug.p12")
            val provisioner = DebugKeystoreProvisioner(file.absolutePath)
            provisioner.ensureAvailable()
            val digest = MessageDigest.getInstance("SHA-256")
            val originalHash = digest.digest(file.readBytes())

            provisioner.ensureAvailable()

            assertContentEquals(originalHash, digest.digest(file.readBytes()))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun failsClearlyWhenTheKeystoreParentIsAFile() {
        val root = Files.createTempDirectory("qtcm-keystore-parent-test").toFile()
        try {
            val parentFile = File(root, "not-a-directory")
            parentFile.writeText("occupied")
            val target = File(parentFile, "debug.p12")

            assertFailsWith<BuildEngineException> {
                DebugKeystoreProvisioner(target.absolutePath).ensureAvailable()
            }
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
