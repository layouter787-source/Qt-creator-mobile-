package com.qtcreatormobile.buildengine

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Credenciais padrao de debug, compativeis com as usadas habitualmente no Android Studio.
 *
 * Esta chave e apenas para instalar/testar builds locais. Builds de release devem usar uma chave
 * privada escolhida e guardada pelo programador.
 */
object DebugKeystoreDefaults {
    const val STORE_PASSWORD = "android"
    const val KEY_ALIAS = "androiddebugkey"
    const val KEY_PASSWORD = "android"
    const val DISTINGUISHED_NAME = "CN=Android Debug,O=Android,C=US"
}

/**
 * Gera e valida um keystore PKCS12 de debug dentro do processo Java do app, sem iniciar o `keytool`
 * nativo (evita a incompatibilidade de tagged pointers de alguns JDKs para Android). O certificado
 * e assinado com RSA/SHA-256 e a escrita final e atomica para nao deixar um keystore parcial.
 *
 * Os parametros [keytoolConfig], [processRunner] e [workingDir] existem so por compatibilidade com
 * quem construia esta classe para o `keytool` e sao ignorados. Origem: adaptado da branch
 * codex/amatch-creator-development.
 */
class DebugKeystoreProvisioner(
    private val keystorePath: String,
    @Suppress("unused") private val keytoolConfig: KeytoolConfig? = null,
    @Suppress("unused") private val processRunner: ProcessRunner? = null,
    @Suppress("unused") private val workingDir: File? = null,
) {
    fun ensureAvailable() {
        val destination = File(keystorePath)
        val parent = destination.absoluteFile.parentFile
            ?: throw BuildEngineException("Nao foi possivel determinar a pasta do keystore de debug.")

        try {
            if (!parent.exists() && !parent.mkdirs()) {
                throw BuildEngineException("Nao foi possivel criar a pasta do keystore: ${parent.absolutePath}")
            }

            if (isUsable(destination)) return
            // Um arquivo existente mas inutilizavel (ex.: vazio, de uma versao antiga) e substituido.

            val temporary = File.createTempFile("debug-keystore-", ".p12", parent)
            try {
                createPkcs12(temporary)
                check(isUsable(temporary)) {
                    "O keystore temporario foi criado, mas a validacao da chave/certificado falhou."
                }

                try {
                    Files.move(
                        temporary.toPath(),
                        destination.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }

                check(isUsable(destination)) {
                    "O keystore final nao passou na validacao depois de ser guardado."
                }
            } finally {
                if (temporary.exists()) temporary.delete()
            }
        } catch (e: Exception) {
            if (e is BuildEngineException) throw e
            throw BuildEngineException("Falha ao gerar o keystore de debug em Java: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun createPkcs12(destination: File) {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - TimeUnit.MINUTES.toMillis(5))
        val notAfter = Date(now + TimeUnit.DAYS.toMillis(10_000))

        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()

        val name = X500Name(DebugKeystoreDefaults.DISTINGUISHED_NAME)
        val serial = BigInteger(160, SecureRandom()).abs().add(BigInteger.ONE)
        val certificateHolder = JcaX509v3CertificateBuilder(
            name,
            serial,
            notBefore,
            notAfter,
            name,
            keyPair.public,
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private))

        val certificate = JcaX509CertificateConverter().getCertificate(certificateHolder)
        certificate.checkValidity(Date())
        certificate.verify(keyPair.public)

        val password = DebugKeystoreDefaults.STORE_PASSWORD.toCharArray()
        val entryPassword = DebugKeystoreDefaults.KEY_PASSWORD.toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12")
        keyStore.load(null, password)
        keyStore.setKeyEntry(DebugKeystoreDefaults.KEY_ALIAS, keyPair.private, entryPassword, arrayOf(certificate))

        FileOutputStream(destination).use { output ->
            keyStore.store(output, password)
            output.fd.sync()
        }
    }

    private fun isUsable(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false

        return try {
            val password = DebugKeystoreDefaults.STORE_PASSWORD.toCharArray()
            val entryPassword = DebugKeystoreDefaults.KEY_PASSWORD.toCharArray()
            val keyStore = KeyStore.getInstance("PKCS12")
            file.inputStream().use { keyStore.load(it, password) }

            if (!keyStore.isKeyEntry(DebugKeystoreDefaults.KEY_ALIAS)) return false
            val privateKey = keyStore.getKey(DebugKeystoreDefaults.KEY_ALIAS, entryPassword) as? PrivateKey ?: return false
            val certificate = keyStore.getCertificate(DebugKeystoreDefaults.KEY_ALIAS) as? X509Certificate ?: return false
            certificate.checkValidity()

            // Prova que a chave privada guardada corresponde a chave publica do certificado.
            val challenge = "Qt Creator Mobile debug keystore validation".toByteArray(Charsets.UTF_8)
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(privateKey)
            signer.update(challenge)
            val signature = signer.sign()

            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(certificate.publicKey)
            verifier.update(challenge)
            verifier.verify(signature)
        } catch (_: Exception) {
            false
        }
    }
}
