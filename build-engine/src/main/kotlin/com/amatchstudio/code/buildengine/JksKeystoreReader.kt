package com.amatchstudio.code.buildengine

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Locale
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.x509.AlgorithmIdentifier

/**
 * Minimal read-only reader for the JKS format. Android's ART does not ship a JKS KeyStore provider,
 * so this parser is used only to import a JKS and convert it to an in-process PKCS12 keystore.
 */
internal object JksKeystoreReader {
    private const val MAGIC = 0xFEEDFEED.toInt()
    private const val KEY_ENTRY = 1
    private const val CERT_ENTRY = 2
    private const val DIGEST_SIZE = 20
    private const val SALT_SIZE = 20
    private const val KEY_PROTECTOR_OID = "1.3.6.1.4.1.42.2.17.1.1"
    private val digestSuffix = "Mighty Aphrodite".toByteArray(Charsets.UTF_8)

    fun looksLikeJks(file: Path): Boolean = runCatching {
        Files.newInputStream(file).use { input ->
            val header = ByteArray(4)
            if (input.read(header) != 4) return@use false
            header.fold(0) { value, byte -> (value shl 8) or (byte.toInt() and 0xff) } == MAGIC
        }
    }.getOrDefault(false)

    fun read(file: Path, storePassword: String, keyPassword: String): List<KeystoreKeyMaterial> {
        val bytes = Files.readAllBytes(file)
        if (bytes.size < 12 + DIGEST_SIZE) throw IOException("O ficheiro JKS está incompleto.")
        verifyStorePassword(bytes, storePassword)

        // Exclude the 20-byte store-password digest from the stream the parser can consume.
        val payload = bytes.copyOfRange(0, bytes.size - DIGEST_SIZE)
        val data = DataInputStream(ByteArrayInputStream(payload))
        if (data.readInt() != MAGIC) throw IOException("O ficheiro não é um JKS.")
        val version = data.readInt()
        if (version != 1 && version != 2) throw IOException("Versão JKS não suportada: $version.")
        val count = data.readInt()
        if (count < 0 || count > payload.size) throw IOException("Número de entradas JKS inválido.")

        val certificates = CertificateFactory.getInstance("X.509")
        val entries = ArrayList<KeystoreKeyMaterial>()
        var keyFailure: Throwable? = null
        repeat(count) {
            when (val tag = data.readInt()) {
                KEY_ENTRY -> {
                    val alias = data.readUTF().lowercase(Locale.ROOT)
                    data.readLong() // creation timestamp
                    val protectedKey = readBlock(data, payload.size)
                    val chainCount = data.readInt()
                    if (chainCount < 0 || chainCount > bytes.size) throw IOException("Cadeia de certificados JKS inválida.")
                    val chain = ArrayList<X509Certificate>(chainCount)
                    repeat(chainCount) {
                        if (version == 2) {
                            val type = data.readUTF()
                            if (type != "X.509" && type != "X509") throw IOException("Certificado JKS não suportado: $type.")
                        }
                        val encoded = readBlock(data, bytes.size)
                        chain += certificates.generateCertificate(ByteArrayInputStream(encoded)) as X509Certificate
                    }
                    // Num ficheiro com várias chaves, cada uma pode ter a sua senha: ficam as que esta abre.
                    if (chain.isNotEmpty()) runCatching { recoverPrivateKey(protectedKey, keyPassword) }
                        .onSuccess { entries += KeystoreKeyMaterial(alias, it, chain) }
                        .onFailure { keyFailure = it }
                }
                CERT_ENTRY -> {
                    data.readUTF()
                    data.readLong()
                    if (version == 2) data.readUTF()
                    readBlock(data, bytes.size) // trusted certificate entry; not a signing key
                }
                else -> throw IOException("Tipo de entrada JKS desconhecido: $tag.")
            }
        }
        if (data.available() != 0) throw IOException("O JKS contém dados inesperados antes do digest final.")
        if (entries.isEmpty()) keyFailure?.let { throw it }
        if (entries.isEmpty()) throw IOException("O JKS não contém uma chave privada com certificado.")
        return entries
    }

    private fun verifyStorePassword(bytes: ByteArray, password: String) {
        val passwordBytes = password.toByteArray(Charsets.UTF_16BE)
        val md = MessageDigest.getInstance("SHA-1")
        md.update(passwordBytes)
        md.update(digestSuffix)
        md.update(bytes, 0, bytes.size - DIGEST_SIZE)
        val expected = md.digest()
        val actual = bytes.copyOfRange(bytes.size - DIGEST_SIZE, bytes.size)
        if (!MessageDigest.isEqual(expected, actual)) {
            throw IOException("Senha do keystore incorreta ou ficheiro JKS alterado.")
        }
    }

    private fun recoverPrivateKey(protectedKey: ByteArray, password: String): PrivateKey {
        val encoded = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(protectedKey))
        if (encoded.size() != 2) throw IOException("Entrada de chave JKS malformada.")
        val algorithm = AlgorithmIdentifier.getInstance(encoded.getObjectAt(0))
        if (algorithm.algorithm.id != KEY_PROTECTOR_OID) throw IOException("Algoritmo de proteção JKS não suportado.")
        val encrypted = ASN1OctetString.getInstance(encoded.getObjectAt(1)).octets
        if (encrypted.size <= SALT_SIZE + DIGEST_SIZE) throw IOException("Chave JKS truncada.")

        val passwordBytes = password.toByteArray(Charsets.UTF_16BE)
        val salt = encrypted.copyOfRange(0, SALT_SIZE)
        val protectedBytes = encrypted.copyOfRange(SALT_SIZE, encrypted.size - DIGEST_SIZE)
        val storedDigest = encrypted.copyOfRange(encrypted.size - DIGEST_SIZE, encrypted.size)
        val plain = ByteArray(protectedBytes.size)
        val md = MessageDigest.getInstance("SHA-1")

        var previous = salt
        var offset = 0
        while (offset < protectedBytes.size) {
            md.reset()
            md.update(passwordBytes)
            md.update(previous)
            val block = md.digest()
            val length = minOf(block.size, protectedBytes.size - offset)
            for (i in 0 until length) {
                plain[offset + i] = (protectedBytes[offset + i].toInt() xor block[i].toInt()).toByte()
            }
            previous = block
            offset += length
        }

        md.reset()
        md.update(passwordBytes)
        md.update(plain)
        if (!MessageDigest.isEqual(md.digest(), storedDigest)) {
            throw IOException("Senha da chave incorreta.")
        }

        val keySpec = PKCS8EncodedKeySpec(plain)
        for (name in listOf("RSA", "EC", "DSA")) {
            val key = runCatching { KeyFactory.getInstance(name).generatePrivate(keySpec) }.getOrNull()
            if (key is PrivateKey) return key
        }
        throw IOException("Algoritmo da chave privada JKS não suportado.")
    }

    private fun readBlock(data: DataInputStream, limit: Int): ByteArray {
        val length = data.readInt()
        if (length < 0 || length > limit || length > data.available()) throw IOException("Bloco JKS inválido.")
        return ByteArray(length).also(data::readFully)
    }
}
