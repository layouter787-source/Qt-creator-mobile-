package com.amatchstudio.code.ide

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GitHubUser(val id: Long, val login: String, val name: String, val scopes: Set<String> = emptySet()) {
    /** Endereço que o GitHub associa à conta sem revelar o e-mail verdadeiro. */
    val commitEmail: String get() = "$id+$login@users.noreply.github.com"
}

data class GitHubRepository(
    val fullName: String,
    val description: String,
    val isPrivate: Boolean,
    val language: String,
    val defaultBranch: String,
    val cloneUrl: String,
    val webUrl: String,
) {
    val name: String get() = fullName.substringAfterLast('/')
    val owner: String get() = fullName.substringBefore('/')
}

/** Uma linha de uma lista do repositório: pull request, issue ou execução do Actions. */
data class GitHubItem(val title: String, val detail: String, val state: String, val webUrl: String)

data class GitHubDeviceCode(val deviceCode: String, val userCode: String, val verificationUrl: String, val intervalSeconds: Int, val expiresInSeconds: Int)

class GitHubException(val status: Int, message: String) : IOException(message)

/** Cliente da API REST do GitHub. O token só é enviado para [apiBase]. */
class GitHubClient(private val token: String, private val apiBase: String = "https://api.github.com") {
    private var lastScopes: Set<String> = emptySet()

    /** Faz um pedido à API. [path] começa por "/" e fica sempre dentro da API. */
    fun request(method: String, path: String, body: String? = null): String {
        require(isApiPath(path)) { "Caminho da API do GitHub inválido: $path" }
        return send(method, URL(apiBase + path), body, redirects = 2)
    }

    private fun send(method: String, url: URL, body: String?, redirects: Int): String {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            // Um redirecionamento para outro servidor levaria o token consigo.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", "AMATCH-Studio-Code")
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            if (status in setOf(301, 302, 307, 308) && redirects > 0) {
                val target = URL(url, connection.getHeaderField("Location").orEmpty())
                if (target.protocol == url.protocol && target.authority == url.authority) return send(method, target, body, redirects - 1)
                throw GitHubException(status, "O GitHub respondeu com um endereço externo, que não foi seguido.")
            }
            connection.getHeaderField("X-OAuth-Scopes")?.let { header ->
                lastScopes = header.split(',').map(String::trim).filter(String::isNotEmpty).toSet()
            }
            val text = (if (status < 400) connection.inputStream else connection.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (status >= 400) throw GitHubException(status, describeError(status, text))
            return text
        } finally {
            connection.disconnect()
        }
    }

    fun user(): GitHubUser = JSONObject(request("GET", "/user")).let {
        GitHubUser(it.getLong("id"), it.getString("login"), it.text("name").ifBlank { it.getString("login") }, lastScopes)
    }

    fun repositories(page: Int = 1): List<GitHubRepository> =
        parseRepositories(request("GET", "/user/repos?sort=pushed&per_page=$PAGE_SIZE&page=$page"))

    fun createRepository(name: String, isPrivate: Boolean): GitHubRepository =
        parseRepository(JSONObject(request("POST", "/user/repos", JSONObject().put("name", name).put("private", isPrivate).toString())))

    fun repository(fullName: String): GitHubRepository = parseRepository(JSONObject(request("GET", "/repos/$fullName")))

    fun pullRequests(fullName: String): List<GitHubItem> = parsePullRequests(request("GET", "/repos/$fullName/pulls?state=all&per_page=30"))
    fun issues(fullName: String): List<GitHubItem> = parseIssues(request("GET", "/repos/$fullName/issues?state=all&per_page=30"))
    fun workflowRuns(fullName: String): List<GitHubItem> = parseRuns(request("GET", "/repos/$fullName/actions/runs?per_page=30"))

    /** Abre um pull request e devolve o endereço dele. */
    fun createPullRequest(fullName: String, title: String, body: String, head: String, base: String): String = JSONObject(
        request(
            "POST", "/repos/$fullName/pulls",
            JSONObject().put("title", title).put("body", body).put("head", head).put("base", base).toString(),
        ),
    ).getString("html_url")

    companion object {
        const val PAGE_SIZE = 50
        /** Repositórios, workflows do Actions, equipas e gists: o que um agente precisa para trabalhar por inteiro. */
        val SCOPES = listOf("repo", "workflow", "read:org", "gist")

        val tokenPageUrl: String
            get() = "https://github.com/settings/tokens/new?scopes=${SCOPES.joinToString(",").encoded()}&description=${"AMATCH Studio Code".encoded()}"

        fun isApiPath(path: String): Boolean =
            path.startsWith("/") && !path.startsWith("//") && path.length <= 2_000 &&
                path.none { it.isWhitespace() || it.isISOControl() || it == '\\' || it == '@' || it == '#' } &&
                path.substringBefore('?').split('/').none { it == ".." || it == "." }

        /** "dono/projeto" de um endereço remoto do GitHub (https ou ssh), ou null se for de outro servidor. */
        fun repositoryOf(remoteUrl: String): String? = REMOTE.matchEntire(remoteUrl.trim())?.let { "${it.groupValues[1]}/${it.groupValues[2]}" }

        private val REMOTE = Regex("(?:https?://(?:[^/@]+@)?github\\.com/|git@github\\.com:|ssh://git@github\\.com/)([\\w.-]+)/([\\w.-]+?)(?:\\.git)?/?")

        internal fun describeError(status: Int, body: String): String {
            val json = runCatching { JSONObject(body) }.getOrNull()
            val message = json?.text("message").orEmpty()
            val detail = json?.optJSONArray("errors")?.objects()?.mapNotNull { it.text("message").ifBlank { null } }?.joinToString("; ").orEmpty()
            val reason = when (status) {
                401 -> "O GitHub não aceitou o token. Pode ter expirado ou sido revogado: liga a conta de novo."
                403 -> "A conta não tem permissão para isto, ou atingiu o limite de pedidos."
                404 -> "Não encontrado, ou o token não dá acesso."
                422 -> "O GitHub recusou os dados."
                else -> "O GitHub respondeu com o erro $status."
            }
            return listOf(reason, message, detail).filter(String::isNotBlank).distinct().joinToString(" ")
        }

        internal fun parseRepositories(json: String): List<GitHubRepository> = JSONArray(json).objects().map(::parseRepository)

        private fun parseRepository(json: JSONObject) = GitHubRepository(
            fullName = json.getString("full_name"),
            description = json.text("description"),
            isPrivate = json.optBoolean("private"),
            language = json.text("language"),
            defaultBranch = json.text("default_branch").ifBlank { "main" },
            cloneUrl = json.getString("clone_url"),
            webUrl = json.getString("html_url"),
        )

        internal fun parsePullRequests(json: String) = JSONArray(json).objects().map {
            val state = if (it.text("merged_at").isNotBlank()) "integrado" else if (it.optBoolean("draft")) "rascunho" else stateLabel(it.text("state"))
            GitHubItem(it.getString("title"), "#${it.getInt("number")} · ${it.optJSONObject("head")?.text("ref").orEmpty()}", state, it.getString("html_url"))
        }

        /** A API devolve também os pull requests na lista de issues. */
        internal fun parseIssues(json: String) = JSONArray(json).objects().filter { !it.has("pull_request") }.map {
            GitHubItem(it.getString("title"), "#${it.getInt("number")} · ${it.optJSONObject("user")?.text("login").orEmpty()}", stateLabel(it.text("state")), it.getString("html_url"))
        }

        internal fun parseRuns(json: String) = JSONObject(json).getJSONArray("workflow_runs").objects().map {
            GitHubItem(
                it.text("display_title").ifBlank { it.text("name") },
                "${it.text("name")} · ${it.text("head_branch")}",
                stateLabel(it.text("conclusion").ifBlank { it.text("status") }),
                it.getString("html_url"),
            )
        }

        private fun stateLabel(state: String) = when (state) {
            "open" -> "aberto"
            "closed" -> "fechado"
            "success" -> "passou"
            "failure", "timed_out", "startup_failure" -> "falhou"
            "cancelled" -> "cancelado"
            "in_progress" -> "a correr"
            "queued", "pending", "waiting" -> "em espera"
            "skipped" -> "ignorado"
            else -> state
        }

        internal fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)
        internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
        internal fun String.encoded(): String = URLEncoder.encode(this, "UTF-8")
    }
}

/** Entrada por código ("device flow"): a pessoa confirma no site e a app nunca vê a palavra-passe. */
class GitHubDeviceLogin(private val clientId: String, private val base: String = "https://github.com") {
    fun start(): GitHubDeviceCode = parseCode(post("/login/device/code", mapOf("client_id" to clientId, "scope" to GitHubClient.SCOPES.joinToString(" "))))

    sealed interface Poll {
        data class Granted(val token: String) : Poll
        data class Waiting(val slowDown: Boolean) : Poll
        data class Refused(val message: String) : Poll
    }

    fun poll(code: GitHubDeviceCode): Poll = parsePoll(
        post(
            "/login/oauth/access_token",
            mapOf("client_id" to clientId, "device_code" to code.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"),
        ),
    )

    private fun post(path: String, form: Map<String, String>): String {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { out ->
                out.write(form.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }.toByteArray())
            }
            val status = connection.responseCode
            if (status >= 400) throw GitHubException(status, "O GitHub não iniciou a ligação (erro $status).")
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    internal companion object {
        fun parseCode(json: String): GitHubDeviceCode = JSONObject(json).let {
            GitHubDeviceCode(it.getString("device_code"), it.getString("user_code"), it.getString("verification_uri"), it.optInt("interval", 5), it.optInt("expires_in", 900))
        }

        fun parsePoll(json: String): Poll {
            val response = JSONObject(json)
            val token = response.optString("access_token")
            return when {
                token.isNotBlank() -> Poll.Granted(token)
                response.optString("error") == "authorization_pending" -> Poll.Waiting(slowDown = false)
                response.optString("error") == "slow_down" -> Poll.Waiting(slowDown = true)
                response.optString("error") == "access_denied" -> Poll.Refused("A ligação foi recusada no GitHub.")
                response.optString("error") == "expired_token" -> Poll.Refused("O código expirou. Pede outro.")
                else -> Poll.Refused(response.optString("error_description").ifBlank { "O GitHub não concluiu a ligação." })
            }
        }
    }
}
