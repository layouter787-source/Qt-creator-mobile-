package com.amatchstudio.code.ide

import android.content.Context
import com.amatchstudio.code.ai.KeyCipher
import java.io.File
import java.util.Base64

/** A conta do GitHub ligada à app. O token fica cifrado com uma chave do Android Keystore. */
class GitHubAccount(context: Context) {
    private val files = context.applicationContext.filesDir
    private val prefs = context.applicationContext.getSharedPreferences("github-account", Context.MODE_PRIVATE)

    val user: GitHubUser?
        get() = prefs.getString("login", null)?.let { login ->
            GitHubUser(prefs.getLong("id", 0), login, prefs.getString("name", login) ?: login, prefs.getStringSet("scopes", emptySet()).orEmpty())
        }

    val token: String get() = KeyCipher.decrypt(prefs.getString("token", "").orEmpty())

    /** Se o terminal e os agentes recebem o acesso à conta. */
    var sharedWithAgents: Boolean
        get() = prefs.getBoolean("share", true)
        set(value) = prefs.edit().putBoolean("share", value).apply()

    fun save(token: String, user: GitHubUser) {
        prefs.edit()
            .putString("token", KeyCipher.encrypt(token)).putLong("id", user.id).putString("login", user.login)
            .putString("name", user.name).putStringSet("scopes", user.scopes)
            .apply()
        seedIdentity(user)
    }

    fun clear() {
        prefs.edit().remove("token").remove("id").remove("login").remove("name").remove("scopes").apply()
    }

    /** Variáveis para o Git da própria app. */
    fun gitEnvironment(): Map<String, String> = GitHubEnvironment.git(token)

    /** Variáveis para o terminal, os agentes e os comandos deles; vazio se a pessoa não quis partilhar. */
    fun agentEnvironment(): Map<String, String> {
        val account = user ?: return emptyMap()
        // O Ubuntu pode ter sido instalado depois de ligar a conta.
        seedIdentity(account)
        return if (sharedWithAgents) GitHubEnvironment.agents(token) else emptyMap()
    }

    /** Sem nome e e-mail o Git recusa commits. Um .gitconfig que já exista não é tocado. */
    private fun seedIdentity(user: GitHubUser) {
        listOf(File(files, "home"), File(files, "ubuntu-runtime/rootfs/root")).forEach { home ->
            val config = File(home, ".gitconfig")
            if ((home.isDirectory || home.name == "home" && home.mkdirs()) && !config.exists()) {
                runCatching { config.writeText(GitHubEnvironment.identity(user)) }
            }
        }
    }
}

internal object GitHubEnvironment {
    /**
     * Autentica o Git só em https://github.com. Vai pelo ambiente, e não pela linha de comandos nem por um ficheiro,
     * para não ficar à vista na lista de processos nem guardado em claro.
     */
    fun git(token: String): Map<String, String> {
        if (token.isBlank()) return emptyMap()
        val basic = Base64.getEncoder().encodeToString("x-access-token:$token".toByteArray())
        return mapOf(
            "GIT_CONFIG_COUNT" to "1",
            "GIT_CONFIG_KEY_0" to "http.https://github.com/.extraHeader",
            "GIT_CONFIG_VALUE_0" to "Authorization: Basic $basic",
        )
    }

    /** O `gh` e os agentes leem estas variáveis. */
    fun agents(token: String): Map<String, String> =
        if (token.isBlank()) emptyMap() else git(token) + mapOf("GH_TOKEN" to token, "GITHUB_TOKEN" to token)

    fun identity(user: GitHubUser): String {
        val name = user.name.filterNot { it.isISOControl() || it == '"' || it == '\\' }.trim().ifBlank { user.login }
        return "[user]\n\tname = \"$name\"\n\temail = ${user.commitEmail}\n[init]\n\tdefaultBranch = main\n"
    }
}
