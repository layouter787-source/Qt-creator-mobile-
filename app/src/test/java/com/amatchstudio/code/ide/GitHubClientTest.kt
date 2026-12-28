package com.amatchstudio.code.ide

import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHubClientTest {
    @Test
    fun onlyPathsInsideTheApiAreAccepted() {
        listOf("/user", "/repos/a/b/pulls?state=all&per_page=5", "/repos/a/b/contents/src/Main.kt").forEach { assertTrue(GitHubClient.isApiPath(it), it) }
        listOf("", "user", "//evil.example/x", "https://evil.example", "/a/../b", "/@evil.example/", "/a b", "/a\nb", "/a\\b", "/a#b").forEach { assertFalse(GitHubClient.isApiPath(it), it) }
    }

    @Test
    fun repositoryNamesComeFromEveryRemoteForm() {
        listOf(
            "https://github.com/dono/meu.projeto.git", "https://github.com/dono/meu.projeto", "https://x@github.com/dono/meu.projeto.git",
            "git@github.com:dono/meu.projeto.git", "ssh://git@github.com/dono/meu.projeto.git",
        ).forEach { assertEquals("dono/meu.projeto", GitHubClient.repositoryOf(it), it) }
        assertNull(GitHubClient.repositoryOf("https://github.com.evil.example/dono/projeto.git"))
        assertNull(GitHubClient.repositoryOf("https://gitlab.com/dono/projeto.git"))
    }

    @Test
    fun listsAreReadFromTheApiFormat() {
        val repository = GitHubClient.parseRepositories(
            """[{"full_name":"a/b","description":null,"private":true,"language":"Kotlin","default_branch":"dev","clone_url":"https://github.com/a/b.git","html_url":"https://github.com/a/b"}]""",
        ).single()
        assertEquals(listOf("a", "b", "", "dev"), listOf(repository.owner, repository.name, repository.description, repository.defaultBranch))
        val pulls = GitHubClient.parsePullRequests(
            """[{"title":"Um","number":1,"state":"closed","merged_at":"2026-01-01","html_url":"u","head":{"ref":"x"}},{"title":"Dois","number":2,"state":"open","merged_at":null,"draft":true,"html_url":"u","head":{"ref":"y"}}]""",
        )
        assertEquals(listOf("integrado", "rascunho"), pulls.map { it.state })
        val issues = GitHubClient.parseIssues("""[{"title":"I","number":3,"state":"open","html_url":"u","user":{"login":"z"}},{"title":"PR","number":4,"state":"open","html_url":"u","pull_request":{}}]""")
        assertEquals(listOf("I"), issues.map { it.title })
        val runs = GitHubClient.parseRuns("""{"workflow_runs":[{"display_title":"T","name":"CI","head_branch":"main","status":"in_progress","conclusion":null,"html_url":"u"}]}""")
        assertEquals("a correr", runs.single().state)
    }

    @Test
    fun requestsCarryTheTokenAndErrorsAreExplained() = withServer { base, seen ->
        val client = GitHubClient("segredo", base)
        val user = client.user()
        assertEquals("7+ana@users.noreply.github.com", user.commitEmail)
        assertEquals(setOf("repo", "gist"), user.scopes)
        assertEquals("Bearer segredo", seen.last())
        val failure = assertFailsWith<GitHubException> { client.request("GET", "/missing") }
        assertEquals(404, failure.status)
        assertFalse(failure.message.orEmpty().contains("segredo"))
        // O token não segue para outro servidor.
        val before = seen.size
        assertFailsWith<GitHubException> { client.request("GET", "/away") }
        assertEquals(before + 1, seen.size)
    }

    private fun withServer(test: (String, List<String>) -> Unit) {
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    val lines = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile(String::isNotEmpty).toList()
                    seen += lines.firstOrNull { line -> line.startsWith("Authorization: ", ignoreCase = true) }.orEmpty().substringAfter(": ")
                    val (status, body) = when (lines.first().split(' ')[1]) {
                        "/user" -> "200 OK" to """{"id":7,"login":"ana","name":null}"""
                        "/away" -> "302 Found\r\nLocation: http://localhost:${server.localPort}/user" to ""
                        else -> "404 Not Found" to """{"message":"Not Found"}"""
                    }
                    it.getOutputStream().write("HTTP/1.1 $status\r\nX-OAuth-Scopes: repo, gist\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }
        server.use { test("http://127.0.0.1:${server.localPort}", seen) }
    }

    @Test
    fun deviceLoginAnswersAreUnderstood() {
        assertEquals("abc", assertIs<GitHubDeviceLogin.Poll.Granted>(GitHubDeviceLogin.parsePoll("""{"access_token":"abc"}""")).token)
        assertFalse(assertIs<GitHubDeviceLogin.Poll.Waiting>(GitHubDeviceLogin.parsePoll("""{"error":"authorization_pending"}""")).slowDown)
        assertTrue(assertIs<GitHubDeviceLogin.Poll.Waiting>(GitHubDeviceLogin.parsePoll("""{"error":"slow_down"}""")).slowDown)
        assertIs<GitHubDeviceLogin.Poll.Refused>(GitHubDeviceLogin.parsePoll("""{"error":"access_denied"}"""))
    }

    @Test
    fun gitCredentialsAreLimitedToGitHub() {
        assertTrue(GitHubEnvironment.agents("").isEmpty())
        val environment = GitHubEnvironment.agents("t0k")
        assertEquals("http.https://github.com/.extraHeader", environment["GIT_CONFIG_KEY_0"])
        assertEquals("x-access-token:t0k", String(Base64.getDecoder().decode(environment.getValue("GIT_CONFIG_VALUE_0").substringAfter("Basic "))))
        assertEquals("t0k", environment["GH_TOKEN"])
        assertContains(GitHubEnvironment.identity(GitHubUser(1, "ana", "Ana \"x\"\n[core]")), "name = \"Ana x[core]\"")
    }

    @Test
    fun syntaxCanFollowTheAppColours() {
        val appearance = AppearanceSettings(themeId = "nord", accent = 0xFF123456.toInt(), amoled = false)
        assertEquals("dracula", EditorSettings(syntaxThemeId = "dracula").resolved(appearance).syntaxThemeId)
        val theme = syntaxTheme(EditorSettings(syntaxThemeId = SYNTAX_FOLLOWS_APP).resolved(appearance).syntaxThemeId)
        assertEquals(0xFF123456.toInt(), theme.keyword)
        assertEquals(IdeThemePresets.first { it.id == "nord" }.background, theme.background)
    }
}
