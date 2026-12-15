package com.amatchstudio.code.buildengine

/**
 * Monta o comando `keytool -genkeypair` (caminho LEGADO).
 *
 * O [DebugKeystoreProvisioner] agora gera o keystore em processo (BouncyCastle) e nao usa mais este
 * comando; ele fica so por compatibilidade com testes e com quem ainda monta o comando do keytool.
 */
object DebugKeystoreCommandBuilder {

    fun build(keystorePath: String, keytoolPath: String): List<String> = listOf(
        keytoolPath,
        "-genkeypair",
        "-keystore", keystorePath,
        "-storepass", DebugKeystoreDefaults.STORE_PASSWORD,
        "-alias", DebugKeystoreDefaults.KEY_ALIAS,
        "-keypass", DebugKeystoreDefaults.KEY_PASSWORD,
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", DebugKeystoreDefaults.DISTINGUISHED_NAME,
    )
}
