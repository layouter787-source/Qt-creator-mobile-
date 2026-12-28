package com.amatchstudio.code.buildengine

import com.android.apksig.ApkSigner as AndroidApkSigner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Faz um Android App Bundle (.aab), o formato que a Google Play pede, a partir do APK que o motor já
 * gerou e verificou. O aapt2 passa o manifesto e os recursos para o formato protobuf; o resto muda só
 * de pasta. Tudo corre neste processo, sem o bundletool nem outra JVM.
 */
object AppBundle {
    /** Versão das regras do bundletool que a Google Play aplica ao dividir este bundle. */
    const val BUNDLETOOL_VERSION = "1.18.3"
    private const val MODULE = "base"
    private val dex = Regex("classes\\d*\\.dex")
    private val signature = Regex("META-INF/(MANIFEST\\.MF|[^/]+\\.(SF|RSA|DSA|EC))", RegexOption.IGNORE_CASE)
    private val abis = mapOf("armeabi" to 1, "armeabi-v7a" to 2, "arm64-v8a" to 3, "x86" to 4, "x86_64" to 5, "riscv64" to 8)

    fun convertCommand(aapt2: String, apk: File, output: File) =
        listOf(aapt2, "convert", "--output-format", "proto", "-o", output.absolutePath, apk.absolutePath)

    /** Os processadores que o bundle serve e os que ficaram de fora por lhes faltar alguma biblioteca. */
    data class Architectures(val included: Set<String>, val left: Set<String>)

    /**
     * O código C++ é compilado para o processador deste aparelho, mas as bibliotecas trazem vários. Um
     * telemóvel que recebesse uma pasta incompleta abria a app e ela fechava logo, por isso só entram
     * os processadores que têm tudo.
     */
    internal fun architectures(names: List<String>): Architectures {
        val byAbi = names.filter { it.startsWith("lib/") && it.count { c -> c == '/' } == 2 }.groupBy({ it.split('/')[1] }, { it.substringAfterLast('/') })
        val everything = byAbi.values.flatten().toSet()
        val complete = byAbi.filterValues { it.toSet() == everything }.keys
        return if (complete.isEmpty()) Architectures(byAbi.keys, emptySet()) else Architectures(complete, byAbi.keys - complete)
    }

    /** [protoApk] é [apk] convertido por [convertCommand]. */
    fun assemble(apk: File, protoApk: File, destination: File): Architectures {
        val temporary = File(destination.absoluteFile.parentFile, destination.name + ".tmp")
        val abiSet = ZipFile(apk).use { zip -> architectures(zip.entries().asSequence().map { it.name }.toList()) }
        try {
            ZipOutputStream(temporary.outputStream().buffered()).use { out ->
                fun put(name: String, content: ByteArray) { out.putNextEntry(entry(name)); out.write(content); out.closeEntry() }
                put("BundleConfig.pb", message(1, message(2, BUNDLETOOL_VERSION.toByteArray())))
                ZipFile(protoApk).use { zip ->
                    val names = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList()
                    check("AndroidManifest.xml" in names) { "O aapt2 não devolveu o manifesto em protobuf." }
                    names.sorted().forEach { name ->
                        val target = when {
                            name == "AndroidManifest.xml" -> "$MODULE/manifest/$name"
                            name == "resources.pb" || name.startsWith("res/") -> "$MODULE/$name"
                            else -> null
                        }
                        if (target != null) { out.putNextEntry(entry(target)); zip.getInputStream(zip.getEntry(name)).use { it.copyTo(out) }; out.closeEntry() }
                    }
                }
                ZipFile(apk).use { zip ->
                    zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.sorted().forEach { name ->
                        val target = when {
                            name == "AndroidManifest.xml" || name == "resources.arsc" || name.startsWith("res/") || signature.matches(name) -> null
                            dex.matches(name) -> "$MODULE/dex/$name"
                            name.startsWith("lib/") -> "$MODULE/$name".takeIf { name.split('/')[1] in abiSet.included }
                            name.startsWith("assets/") -> "$MODULE/$name"
                            else -> "$MODULE/root/$name"
                        }
                        if (target != null) { out.putNextEntry(entry(target)); zip.getInputStream(zip.getEntry(name)).use { it.copyTo(out) }; out.closeEntry() }
                    }
                }
                // Diz à Play que pasta serve cada processador, para cada telemóvel receber só a sua.
                if (abiSet.included.isNotEmpty()) put("$MODULE/native.pb", abiSet.included.sorted().map { abi ->
                    val alias = abis[abi] ?: throw BuildEngineException("Arquitetura desconhecida no APK: $abi.")
                    message(1, message(1, "lib/$abi".toByteArray()) + message(2, message(1, byteArrayOf(8, alias.toByte()))))
                }.fold(ByteArray(0)) { all, part -> all + part })
            }
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return abiSet
        } finally {
            temporary.delete()
        }
    }

    /** Assina o bundle como um JAR, que é como a Google Play o verifica, e confirma cada ficheiro. */
    fun sign(bundle: File, config: ApkSignerConfig): PackagingStepResult {
        val started = System.nanoTime()
        val temporary = File(bundle.absoluteFile.parentFile, bundle.name + ".signed.tmp")
        return try {
            val material = KeystoreCrypto.signingMaterial(File(config.keystorePath).toPath(), config.keystorePassword, config.keyAlias, config.keyPassword)
                ?: error("alias '${config.keyAlias}' não encontrado ou senha incorreta")
            val signer = AndroidApkSigner.SignerConfig.Builder(material.alias, material.privateKey, material.certificateChain).build()
            AndroidApkSigner.Builder(listOf(signer))
                .setInputApk(bundle).setOutputApk(temporary)
                // Um bundle não tem manifesto binário de onde ler isto; a partir da API 18 a assinatura usa SHA-256.
                .setMinSdkVersion(18)
                .setV1SigningEnabled(true).setV2SigningEnabled(false).setV3SigningEnabled(false).setV4SigningEnabled(false)
                .build().sign()
            verify(temporary, material.certificateChain.first().encoded)
            Files.move(temporary.toPath(), bundle.toPath(), StandardCopyOption.REPLACE_EXISTING)
            PackagingStepResult(
                true, "AAB assinado e verificado. Certificado SHA-256 " + KeystoreCrypto.fingerprint("SHA-256", material.certificateChain.first().encoded),
                durationMs = (System.nanoTime() - started) / 1_000_000,
            )
        } catch (failure: Throwable) {
            PackagingStepResult(false, "Falha ao assinar o AAB: ${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            temporary.delete()
        }
    }

    /** Cada ficheiro tem de estar assinado por [certificate]; um byte trocado faz a leitura falhar. */
    internal fun verify(bundle: File, certificate: ByteArray) = JarFile(bundle, true).use { jar ->
        val buffer = ByteArray(1 shl 16)
        jar.entries().asSequence().filterNot { it.isDirectory || signature.matches(it.name) }.forEach { entry ->
            jar.getInputStream(entry).use { while (it.read(buffer) >= 0) Unit }
            check(entry.certificates?.firstOrNull()?.encoded.contentEquals(certificate)) { "${entry.name} ficou sem assinatura" }
        }
    }

    // Data fixa: o mesmo projeto dá sempre o mesmo bundle.
    private fun entry(name: String) = ZipEntry(name).apply { time = 315_619_200_000 }

    /** Um campo protobuf com comprimento: chega para as duas mensagens pequenas que um bundle precisa. */
    private fun message(field: Int, content: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(field shl 3 or 2)
        var size = content.size
        while (size > 0x7f) { write(size and 0x7f or 0x80); size = size ushr 7 }
        write(size)
        write(content)
    }.toByteArray()
}
