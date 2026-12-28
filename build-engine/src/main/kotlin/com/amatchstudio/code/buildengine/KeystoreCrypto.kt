package com.amatchstudio.code.buildengine

import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Provider
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.DERBMPString
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.PKCS12PfxPduBuilder
import org.bouncycastle.pkcs.PKCS12SafeBagBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS12SafeBagBuilder
import org.bouncycastle.pkcs.jcajce.JcePKCS12MacCalculatorBuilder
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEOutputEncryptorBuilder

data class KeystoreOperationResult(
    val succeeded: Boolean,
    val message: String,
    /** PKCS12 stores the key with the store password. */
    val keyPassword: String? = null,
)

data class KeystoreValidationResult(
    val valid: Boolean,
    val aliases: List<String>,
    val error: String? = null,
)

data class KeystoreCertificateInfo(
    val alias: String,
    val subject: String,
    val issuer: String,
    val validFrom: Long,
    val validUntil: Long,
    val sha1: String,
    val sha256: String,
    val algorithm: String = "",
    val keyBits: Int = 0,
)

data class KeystoreKeyMaterial(
    val alias: String,
    val privateKey: PrivateKey,
    val certificateChain: List<X509Certificate>,
)

/**
 * On-device keystore operations. This deliberately does not invoke keytool or start another JVM:
 * key generation, PKCS12 writing, keystore import/inspection and APK signing all run in this process.
 *
 * PKCS12 is written with Bouncy Castle's interoperable legacy PBE profile so Android's platform
 * PKCS12 reader can open the result. When importing a modern PBES2/PBKDF2 PKCS12 or a JKS file,
 * the source key and certificate chain are read in-process and re-packaged as this PKCS12 format.
 */
object KeystoreCrypto {
    private val bc: Provider by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { BouncyCastleProvider() }

    /** 22 de outubro de 2033, UTC: a Google Play recusa certificados que acabem antes. */
    const val PLAY_MINIMUM_EXPIRY = 2_013_552_000_000L

    fun create(
        destination: Path,
        storePassword: String,
        alias: String,
        commonName: String,
        organization: String = "",
        country: String = "",
        validityYears: Int = 25,
        keySize: Int = 2048,
        /** Chave descartável com senha pública (debug): iterações altas só atrasariam cada compilação. */
        disposable: Boolean = false,
    ): KeystoreOperationResult {
        if (storePassword.length < 6) return KeystoreOperationResult(false, "A senha precisa ter pelo menos 6 caracteres.")
        if (alias.isBlank()) return KeystoreOperationResult(false, "O alias da chave não pode ficar vazio.")
        if (commonName.isBlank()) return KeystoreOperationResult(false, "Informe o nome do titular (CN).")

        val parent = destination.toAbsolutePath().parent
            ?: return KeystoreOperationResult(false, "Não foi possível determinar a pasta do keystore.")
        var temporary: Path? = null
        return try {
            Files.createDirectories(parent)
            temporary = Files.createTempFile(parent, "amatch-keystore-", ".p12")

            val generator = KeyPairGenerator.getInstance("RSA", bc)
            generator.initialize(keySize.coerceIn(2048, 4096), SecureRandom())
            val pair = generator.generateKeyPair()

            val subject = X500NameBuilder(BCStyle.INSTANCE).apply {
                addRDN(BCStyle.CN, commonName.trim())
                organization.trim().takeIf { it.isNotEmpty() }?.let { addRDN(BCStyle.O, it) }
                country.trim().takeIf { it.matches(Regex("[A-Za-z]{2}")) }
                    ?.let { addRDN(BCStyle.C, it.uppercase()) }
            }.build()

            val now = System.currentTimeMillis()
            val notBefore = Date(now - 5 * 60 * 1000L)
            val notAfter = Date(now + validityYears.coerceIn(1, 100) * 365L * 24 * 60 * 60 * 1000)
            val serial = BigInteger(159, SecureRandom()).abs().add(BigInteger.ONE)
            val holder = JcaX509v3CertificateBuilder(
                subject, serial, notBefore, notAfter, subject, pair.public,
            ).build(
                JcaContentSignerBuilder("SHA256withRSA").setProvider(bc).build(pair.private),
            )
            val certificate = JcaX509CertificateConverter().setProvider(bc).getCertificate(holder)
            certificate.checkValidity(Date())
            certificate.verify(pair.public, bc)

            val password = storePassword.toCharArray()
            Files.write(temporary, pkcs12(alias, pair.private, listOf(certificate), password, if (disposable) DISPOSABLE_ITERATIONS else ITERATIONS))

            // Verify the file using the same reader the signer will use before publishing it.
            val material = signingMaterial(temporary, storePassword, alias, storePassword)
                ?: error("O keystore foi escrito, mas a chave não pôde ser reaberta.")
            check(material.certificateChain.isNotEmpty()) { "O certificado não foi gravado." }
            moveAtomically(temporary, destination)
            temporary = null
            KeystoreOperationResult(true, "Keystore criado.", storePassword)
        } catch (t: Throwable) {
            KeystoreOperationResult(false, "Falha ao criar o keystore: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            temporary?.let { runCatching { Files.deleteIfExists(it) } }
        }
    }

    /**
     * PKCS12 com o perfil que qualquer Android e JDK abre. O escritor do Bouncy Castle faz 51 200 iterações por
     * passo, sem forma de o mudar, e criar uma chave levava minutos num processador lento.
     */
    private fun pkcs12(alias: String, key: PrivateKey, chain: List<X509Certificate>, password: CharArray, iterations: Int): ByteArray {
        val encryptor = JcePKCSPBEOutputEncryptorBuilder(PKCSObjectIdentifiers.pbeWithSHAAnd3_KeyTripleDES_CBC)
            .setProvider(bc).setIterationCount(iterations).build(password)
        val keyId = JcaX509ExtensionUtils().createSubjectKeyIdentifier(chain.first().publicKey)
        fun PKCS12SafeBagBuilder.named() = apply {
            addBagAttribute(PKCSObjectIdentifiers.pkcs_9_at_friendlyName, DERBMPString(alias))
            addBagAttribute(PKCSObjectIdentifiers.pkcs_9_at_localKeyId, keyId)
        }.build()
        // Só o certificado da chave leva o nome; os da autoridade que o emitiu seguem atrás.
        val certificates = chain.mapIndexed { index, certificate -> JcaPKCS12SafeBagBuilder(certificate).let { if (index == 0) it.named() else it.build() } }
        return PKCS12PfxPduBuilder()
            .addEncryptedData(encryptor, certificates.toTypedArray())
            .addData(JcaPKCS12SafeBagBuilder(key, encryptor).named())
            .build(JcePKCS12MacCalculatorBuilder().setProvider(bc).setIterationCount(iterations), password)
            .getEncoded(ASN1Encoding.DL)
    }

    fun validate(file: Path, storePassword: String, keyPassword: String = storePassword): KeystoreValidationResult =
        try {
            val entries = readEntries(file, storePassword, keyPassword)
            if (entries.isEmpty()) KeystoreValidationResult(false, emptyList(), "O arquivo não contém uma chave privada utilizável.")
            else KeystoreValidationResult(true, entries.map { it.alias })
        } catch (t: Throwable) {
            KeystoreValidationResult(false, emptyList(), t.message ?: "Não foi possível abrir o keystore.")
        }

    fun signingMaterial(
        file: Path,
        storePassword: String,
        alias: String,
        keyPassword: String = storePassword,
    ): KeystoreKeyMaterial? = runCatching {
        readEntries(file, storePassword, keyPassword)
            .firstOrNull { it.alias == alias || it.alias.equals(alias, ignoreCase = true) }
    }.getOrNull()

    fun inspect(file: Path, storePassword: String, alias: String, keyPassword: String = storePassword): KeystoreCertificateInfo? =
        runCatching {
            val material = signingMaterial(file, storePassword, alias, keyPassword) ?: return null
            val certificate = material.certificateChain.first()
            val der = certificate.encoded
            KeystoreCertificateInfo(
                alias = material.alias,
                subject = certificate.subjectX500Principal.name,
                issuer = certificate.issuerX500Principal.name,
                validFrom = certificate.notBefore.time,
                validUntil = certificate.notAfter.time,
                sha1 = fingerprint("SHA-1", der),
                sha256 = fingerprint("SHA-256", der),
                algorithm = certificate.publicKey.algorithm,
                keyBits = when (val key = certificate.publicKey) {
                    is java.security.interfaces.RSAKey -> key.modulus.bitLength()
                    is java.security.interfaces.ECKey -> key.params.order.bitLength()
                    is java.security.interfaces.DSAKey -> key.params.p.bitLength()
                    else -> 0
                },
            )
        }.getOrNull()

    /** O certificado público em PEM, que a Google Play pede para registar a chave de envio. */
    fun certificatePem(file: Path, storePassword: String, alias: String, keyPassword: String = storePassword): String? =
        signingMaterial(file, storePassword, alias, keyPassword)?.certificateChain?.firstOrNull()?.let { certificate ->
            val body = java.util.Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded)
            "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
        }

    /**
     * Imports any supported JKS/PKCS12 key into an Android-readable PKCS12 file. The private key
     * and certificate chain are preserved, so the signing identity/fingerprints do not change.
     */
    fun copyForSigning(
        source: Path,
        destination: Path,
        storePassword: String,
        alias: String,
        keyPassword: String = storePassword,
    ): KeystoreOperationResult {
        var temporary: Path? = null
        return try {
            val material = signingMaterial(source, storePassword, alias, keyPassword)
                ?: error("Não foi possível abrir a chave '$alias'. Confirme a senha, o alias e o ficheiro.")
            require(material.certificateChain.isNotEmpty()) { "A chave não possui uma cadeia de certificados." }

            val parent = destination.toAbsolutePath().parent
                ?: error("Não foi possível determinar a pasta de destino.")
            Files.createDirectories(parent)
            temporary = Files.createTempFile(parent, "amatch-import-", ".p12")

            Files.write(temporary, pkcs12(material.alias, material.privateKey, material.certificateChain, storePassword.toCharArray(), ITERATIONS))

            val check = signingMaterial(temporary, storePassword, material.alias, storePassword)
                ?: error("A cópia convertida não passou na validação.")
            require(check.certificateChain.first().encoded.contentEquals(material.certificateChain.first().encoded)) {
                "A conversão alterou o certificado de assinatura."
            }
            moveAtomically(temporary, destination)
            temporary = null
            KeystoreOperationResult(true, "Keystore importado e normalizado para PKCS12.", storePassword)
        } catch (t: Throwable) {
            KeystoreOperationResult(false, "Falha ao importar o keystore: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            temporary?.let { runCatching { Files.deleteIfExists(it) } }
        }
    }

    private const val DISPOSABLE_ITERATIONS = 1_000
    /** O mesmo que o keytool usa. */
    private const val ITERATIONS = 10_000

    /** Último keystore aberto. Abrir um PKCS12 é caro de propósito e uma compilação consulta-o várias vezes. */
    @Volatile private var lastRead: Pair<String, List<KeystoreKeyMaterial>>? = null

    private fun readEntries(file: Path, storePassword: String, keyPassword: String): List<KeystoreKeyMaterial> {
        require(Files.isRegularFile(file)) { "Ficheiro de keystore não encontrado: ${file.fileName}" }
        val digest = MessageDigest.getInstance("SHA-256").apply { update(Files.readAllBytes(file)) }
        listOf(storePassword, keyPassword).forEach { digest.update(0); digest.update(it.toByteArray()) }
        val key = digest.digest().joinToString("") { "%02x".format(it) }
        lastRead?.takeIf { it.first == key }?.let { return it.second }
        return openEntries(file, storePassword, keyPassword).also { lastRead = key to it }
    }

    private fun openEntries(file: Path, storePassword: String, keyPassword: String): List<KeystoreKeyMaterial> {

        if (JksKeystoreReader.looksLikeJks(file)) {
            return JksKeystoreReader.read(file, storePassword, keyPassword)
        }

        var lastFailure: Throwable? = null
        // Android's stock provider first; Bouncy Castle handles PBES2/PBKDF2 PKCS12 files from newer JDKs.
        // BKS é o formato antigo do Android.
        for ((type, provider) in listOf("PKCS12" to null, "PKCS12" to bc, "BKS" to bc)) {
            try {
                val store = if (provider == null) KeyStore.getInstance(type)
                    else KeyStore.getInstance(type, provider)
                Files.newInputStream(file).use { store.load(it, storePassword.toCharArray()) }
                val result = store.aliases().toList().mapNotNull { entryAlias ->
                    if (!store.isKeyEntry(entryAlias)) return@mapNotNull null
                    val privateKey = listOf(keyPassword, storePassword).distinct().firstNotNullOfOrNull { candidate ->
                        runCatching { store.getKey(entryAlias, candidate.toCharArray()) as? PrivateKey }.getOrNull()
                    } ?: return@mapNotNull null
                    val chain = store.getCertificateChain(entryAlias)
                        ?.mapNotNull { it as? X509Certificate }.orEmpty()
                    if (chain.isEmpty()) null else KeystoreKeyMaterial(entryAlias, privateKey, chain)
                }
                if (result.isNotEmpty()) return result
                lastFailure = IllegalArgumentException("O alias não contém uma chave privada que a senha fornecida consiga abrir.")
            } catch (t: Throwable) {
                // O BKS é a última tentativa; o erro dele não diz nada sobre um PKCS12.
                if (type == "PKCS12" || lastFailure == null) lastFailure = t
                val reason = generateSequence(t) { it.cause }.mapNotNull { it.message }.joinToString(" ").lowercase()
                if ("wrong password" in reason || "password was incorrect" in reason) throw IllegalArgumentException("A senha do keystore está errada.", t)
            }
        }
        throw IllegalArgumentException(
            "O ficheiro não é um keystore PKCS12, JKS ou BKS legível: ${lastFailure?.message ?: "formato inválido"}.",
            lastFailure,
        )
    }

    private fun moveAtomically(source: Path, destination: Path) {
        try {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    internal fun fingerprint(algorithm: String, bytes: ByteArray): String =
        MessageDigest.getInstance(algorithm).digest(bytes).joinToString(":") { "%02X".format(it) }
}
