package com.amatchstudio.code.buildengine

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Provisiona a chave debug inteiramente em processo Java.
 * Não executa o lançador nativo keytool, nem inicia uma segunda JVM no Android.
 */
object DebugKeystoreDefaults {
    const val STORE_PASSWORD = "android"
    const val KEY_ALIAS = "androiddebugkey"
    const val KEY_PASSWORD = "android"
    const val DISTINGUISHED_NAME = "CN=Android Debug,O=Android,C=US"
}

class DebugKeystoreProvisioner(
    private val keystorePath: String,
    @Suppress("unused") private val keytoolConfig: KeytoolConfig? = null,
    @Suppress("unused") private val processRunner: ProcessRunner? = null,
    @Suppress("unused") private val workingDir: File? = null,
) {
    fun ensureAvailable() {
        val destination = File(keystorePath)
        val parent = destination.absoluteFile.parentFile
            ?: throw BuildEngineException("Não foi possível determinar a pasta do keystore de debug.")

        try {
            if (!parent.exists() && !parent.mkdirs()) {
                throw BuildEngineException("Não foi possível criar a pasta do keystore: ${parent.absolutePath}")
            }
            if (isUsable(destination)) return

            val temporary = File.createTempFile("debug-keystore-", ".p12", parent)
            try {
                val created = KeystoreCrypto.create(
                    temporary.toPath(),
                    DebugKeystoreDefaults.STORE_PASSWORD,
                    DebugKeystoreDefaults.KEY_ALIAS,
                    commonName = "Android Debug",
                    organization = "Android",
                    country = "US",
                    validityYears = 30,
                    keySize = 2048,
                    disposable = true,
                )
                check(created.succeeded) { created.message }
                check(isUsable(temporary)) {
                    "O keystore temporário foi criado, mas a chave/certificado não passou na validação."
                }

                try {
                    Files.move(
                        temporary.toPath(),
                        destination.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: Exception) {
                    Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }

                check(isUsable(destination)) {
                    "O keystore final não passou na validação depois de ser guardado."
                }
            } finally {
                if (temporary.exists()) temporary.delete()
            }
        } catch (e: Exception) {
            if (e is BuildEngineException) throw e
            throw BuildEngineException("Falha ao gerar o keystore de debug em Java: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun isUsable(file: File): Boolean =
        file.isFile && file.length() > 0L &&
            KeystoreCrypto.signingMaterial(
                file.toPath(),
                DebugKeystoreDefaults.STORE_PASSWORD,
                DebugKeystoreDefaults.KEY_ALIAS,
                DebugKeystoreDefaults.KEY_PASSWORD,
            ) != null
}
