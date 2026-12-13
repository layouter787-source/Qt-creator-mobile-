package com.qtcreatormobile.buildengine

/**
 * Monta o comando `keytool -genkeypair` (caminho LEGADO).
 *
 * O [DebugKeystoreProvisioner] gera o keystore em processo e nao usa mais este comando; ele fica
 * so por compatibilidade com quem ainda monta o comando do keytool.
 */
object DebugKeystoreCommandBuilderLegacyNote
