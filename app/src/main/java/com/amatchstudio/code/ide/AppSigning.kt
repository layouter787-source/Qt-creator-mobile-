package com.amatchstudio.code.ide

import android.content.Context
import com.amatchstudio.code.buildengine.DebugKeystoreDefaults
import com.amatchstudio.code.buildengine.KeystoreCrypto
import com.amatchstudio.code.buildengine.PackagingLayout
import com.amatchstudio.code.projectmodel.ProjectModelLoader
import java.io.File

/**
 * O Android só atualiza uma app com a chave que assinou a que está instalada. Aqui descobre-se qual foi,
 * para escolher essa chave ou explicar porque é que a atualização vai ser recusada.
 */
internal object AppSigning {
    /** Quem assinou a cópia instalada neste aparelho. */
    sealed interface Installed {
        data object None : Installed
        /** Foi o botão Executar, com a chave de teste. */
        data object TestBuild : Installed
        data class Known(val key: KeystoreEntry) : Installed
        data object Foreign : Installed
    }

    fun packageOf(project: File): String? = runCatching { ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(project)).packageName }.getOrNull()

    fun installed(context: Context, packageName: String, keys: List<KeystoreEntry>): Installed {
        val signers = ApkInstaller.certificates(context, packageName)
        if (signers.isEmpty()) return Installed.None
        val store = KeystoreStore(context)
        keys.firstOrNull { store.certificate(it) in signers }?.let { return Installed.Known(it) }
        val test = File(context.filesDir, "toolchain/${PackagingLayout.SUBDIR}/${PackagingLayout.DEBUG_KEYSTORE}")
        val testCertificate = if (test.isFile) certificate(test, DebugKeystoreDefaults.STORE_PASSWORD, DebugKeystoreDefaults.KEY_ALIAS, DebugKeystoreDefaults.KEY_PASSWORD) else null
        return if (testCertificate != null && testCertificate in signers) Installed.TestBuild else Installed.Foreign
    }

    private fun certificate(file: File, password: String, alias: String, keyPassword: String): String? =
        KeystoreCrypto.inspect(file.toPath(), password, alias, keyPassword)?.sha256

    /**
     * A chave a usar: a que o projeto já usou; senão a que assinou a app instalada; senão a que esta app
     * (pelo nome do pacote) já usou, mesmo que a pasta do projeto tenha mudado; só no fim a escolhida em geral.
     * Se a chave do projeto já não existe, nunca se troca por outra às escondidas.
     */
    fun choose(own: String?, installed: String?, app: String?, selected: String?, available: List<String>): String? {
        val used = own ?: app
        if (used != null && used in available) return used
        if (installed != null && installed in available) return installed
        if (used != null) return null
        return selected?.takeIf { it in available } ?: available.firstOrNull()
    }

    /** O número a propor: sobe sozinho quando o atual já saiu numa versão assinada. */
    fun nextCode(current: Int, released: Long): Int =
        if (released >= current && released < Int.MAX_VALUE) (released + 1).toInt() else current

    /** O que dizer antes de compilar, ou null se a nova versão atualiza a instalada. */
    fun warning(installed: Installed, chosen: String?): String? = when (installed) {
        Installed.None -> null
        Installed.TestBuild -> "Tens instalada a versão de teste, do botão Executar, que usa outra chave. Para instalar esta, desinstala a de teste uma vez. Daí em diante as versões assinadas atualizam-se normalmente."
        Installed.Foreign -> "A app instalada foi assinada com uma chave que não está aqui. Se tens uma cópia dessa chave, importa-a para poderes atualizar a app."
        is Installed.Known -> if (installed.key.id == chosen) null else "A app instalada foi assinada com a chave \"${installed.key.name}\". Só essa a consegue atualizar."
    }
}
