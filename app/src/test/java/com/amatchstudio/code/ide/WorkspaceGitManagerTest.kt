package com.amatchstudio.code.ide

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceGitManagerTest {
    private lateinit var temp: Path
    private lateinit var privateFiles: File
    private lateinit var repo: File
    private lateinit var manager: WorkspaceGitManager
    private lateinit var initialBranch: String

    @BeforeTest
    fun setUp() {
        temp = Files.createTempDirectory("amatch-git-test")
        privateFiles = temp.resolve("private").toFile().apply { mkdirs() }
        val git = File(privateFiles, "usr/bin/git").apply { parentFile?.mkdirs() }
        val systemGit = findSystemGit()
        systemGit.copyTo(git, overwrite = true)
        git.setExecutable(true, false)

        repo = temp.resolve("workspace").toFile().apply { mkdirs() }
        manager = WorkspaceGitManager(privateFiles)
        assertTrue(manager.isAvailable(), "Git test executable should be available")

        command(repo, "init", "-q")
        command(repo, "config", "user.name", "AMATCH Tests")
        command(repo, "config", "user.email", "tests@example.invalid")
        File(repo, "README.md").writeText("# test workspace\n")
        assertTrue(manager.stageAll(repo).successful)
        assertTrue(manager.commit(repo, "Initial test commit").successful)
        initialBranch = manager.inspect(repo).getOrThrow().branch
    }

    @AfterTest
    fun tearDown() {
        temp.toFile().deleteRecursively()
    }

    @Test
    fun inspectReturnsBranchAndCleanState() {
        val snapshot = manager.inspect(repo).getOrThrow()
        assertEquals(initialBranch, snapshot.branch)
        assertTrue(snapshot.status.contains("##"))
        assertFalse(snapshot.status.contains("?? README.md"))
        assertTrue(snapshot.recentCommits.contains("Initial test commit"))
    }

    @Test
    fun stageAndCommitTrackWorkspaceChanges() {
        val source = File(repo, "src/Main.kt")
        source.parentFile?.mkdirs()
        source.writeText("fun main() = Unit\n")

        val stage = manager.stage(repo, "src/Main.kt")
        assertTrue(stage.successful, stage.output)

        val commit = manager.commit(repo, "Add main source")
        assertTrue(commit.successful, commit.output)

        val snapshot = manager.inspect(repo).getOrThrow()
        assertTrue(snapshot.recentCommits.contains("Add main source"))
        assertFalse(snapshot.status.contains("??"))
        assertFalse(snapshot.status.contains(" M "))
    }

    @Test
    fun pathTraversalIsRejectedBeforeCallingGit() {
        assertFailsWith<IllegalArgumentException> {
            manager.stage(repo, "../outside.txt")
        }
        assertFailsWith<IllegalArgumentException> {
            manager.unstage(repo, ".git/config")
        }
    }

    @Test
    fun switchingBranchesRefusesToDiscardLocalChanges() {
        val file = File(repo, "dirty.txt")
        file.writeText("uncommitted\n")

        val failure = assertFailsWith<IllegalArgumentException> {
            manager.switchBranch(repo, initialBranch)
        }
        assertTrue(failure.message.orEmpty().contains("alterações locais"))
        assertTrue(file.isFile)
    }

    @Test
    fun createAndSwitchBranchesWorksOnlyOnCleanWorkspace() {
        val created = manager.createBranch(repo, "feature/dev-tools")
        assertTrue(created.successful, created.output)
        assertEquals("feature/dev-tools", manager.inspect(repo).getOrThrow().branch)

        val switched = manager.switchBranch(repo, initialBranch)
        assertTrue(switched.successful, switched.output)
        assertEquals(initialBranch, manager.inspect(repo).getOrThrow().branch)
    }

    @Test
    fun invalidBranchNamesAndEmptyCommitMessagesAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            manager.createBranch(repo, "../../unexpected")
        }
        assertFailsWith<IllegalArgumentException> {
            manager.commit(repo, "   ")
        }
    }

    @Test
    fun pullRefusesDirtyWorkspace() {
        File(repo, "dirty.txt").writeText("do not overwrite\n")
        val failure = assertFailsWith<IllegalArgumentException> {
            manager.pullFastForward(repo)
        }
        assertTrue(failure.message.orEmpty().contains("alterações locais"))
    }

    @Test
    fun stageAllRefusesUntrackedEnvironmentSecrets() {
        File(repo, ".env").writeText("API_TOKEN=do-not-commit\n")
        val failure = assertFailsWith<IllegalArgumentException> {
            manager.stageAll(repo)
        }
        assertTrue(failure.message.orEmpty().contains("potencialmente sensível"))
        assertTrue(commandStatus(repo).contains("?? .env"))
    }

    @Test
    fun commitRefusesSensitiveFilesAlreadyInStaging() {
        File(repo, "release-signing.jks").writeText("not a real keystore")
        command(repo, "add", "--", "release-signing.jks")
        val failure = assertFailsWith<IllegalArgumentException> {
            manager.commit(repo, "Do not commit secrets")
        }
        assertTrue(failure.message.orEmpty().contains("potencialmente sensível"))
    }

    @Test
    fun sensitiveFileCanBeUnstagedAfterDirectAccidentalStage() {
        File(repo, ".env").writeText("API_TOKEN=do-not-commit\n")
        command(repo, "add", "--", ".env")
        val result = manager.unstage(repo, ".env")
        assertTrue(result.successful, result.output)
        assertTrue(commandStatus(repo).contains("?? .env"))
    }

    @Test
    fun displayedRemoteUrlsRedactEmbeddedCredentials() {
        command(repo, "remote", "add", "origin", "https://user:secret-token@github.com/example/repo.git")
        val remotes = manager.inspect(repo).getOrThrow().remotes.joinToString("\n")
        assertTrue(remotes.contains("[credentials]@"))
        assertFalse(remotes.contains("secret-token"))
        assertFalse(remotes.contains("user:"))
    }

    @Test
    fun overviewDescribesChangesIncludingRenamesAndSpaces() {
        File(repo, "README.md").renameTo(File(repo, "LEIA ME.md"))
        command(repo, "add", "-A")
        File(repo, "ola mundo.txt").writeText("novo\n")
        val overview = assertNotNull(manager.overview(repo))
        assertEquals(listOf("LEIA ME.md" to 'R', "ola mundo.txt" to 'N'), overview.changes.map { it.path to it.letter })
        assertEquals("Initial test commit", overview.commits.single().subject)
        assertNull(overview.remoteUrl)
        assertNull(overview.upstream)
        assertContains(manager.fileDiff(repo, overview.changes.last()), "+novo")
    }

    @Test
    fun aFolderInsideAnotherRepositoryIsNotTakenForOne() {
        assertNull(manager.overview(File(repo, "inner").apply { mkdirs() }))
    }

    @Test
    fun aNewProjectGetsItsFirstCommit() {
        val project = temp.resolve("novo").toFile().apply { mkdirs() }
        File(project, "Main.kt").writeText("fun main() = Unit\n")
        File(project, "build").mkdirs()
        File(project, ".amatch/build-cache").mkdirs()
        File(project, ".amatch/build-cache/x").writeText("x")
        File(project, ".gitignore").writeText("/build/\nnotas.txt")
        File(project, "build/app.apk").writeText("x")
        assertTrue(manager.initialize(project).successful)
        assertEquals("main", manager.overview(project)?.branch)
        assertEquals(listOf(".gitignore", "Main.kt"), manager.overview(project)?.changes?.map { it.path })
        assertTrue(File(project, ".gitignore").readText().startsWith("/build/\nnotas.txt\n.amatch/\n"))
        assertTrue(manager.setIdentity(project, "Teste", "teste@example.invalid").successful)
        val result = manager.commitChanges(project, "Primeiro commit")
        assertTrue(result.successful, result.output)
        val overview = assertNotNull(manager.overview(project))
        assertTrue(overview.changes.isEmpty())
        assertEquals("Primeiro commit", overview.commits.single().subject)
    }

    @Test
    fun commitTakesOnlyTheChosenFiles() {
        File(repo, "a.txt").writeText("a")
        File(repo, "b.txt").writeText("b")
        manager.stage(repo, "a.txt")
        assertTrue(manager.commitChanges(repo, "Só o a").successful)
        assertEquals(listOf("b.txt"), manager.overview(repo)?.changes?.map { it.path })
    }

    @Test
    fun aDeletedFileCanBeStaged() {
        File(repo, "README.md").delete()
        val result = manager.stage(repo, "README.md")
        assertTrue(result.successful, result.output)
        assertEquals('D', manager.overview(repo)?.changes?.single()?.staged)
    }

    @Test
    fun aheadAndBehindAreCounted() {
        val remote = temp.resolve("remote.git").toFile().apply { mkdirs() }
        command(remote, "init", "-q", "--bare")
        command(repo, "remote", "add", "origin", remote.absolutePath)
        val pushed = manager.push(repo)
        assertTrue(pushed.successful, pushed.output)
        File(repo, "a.txt").writeText("a")
        manager.commitChanges(repo, "Mais um")
        val overview = assertNotNull(manager.overview(repo))
        assertEquals("origin/$initialBranch", overview.upstream)
        assertEquals(1 to 0, overview.ahead to overview.behind)
    }

    @Test
    fun sourceFilesThatMentionTokensAreNotSecrets() {
        File(repo, "TokenParser.kt").writeText("class TokenParser")
        assertTrue(manager.stage(repo, "TokenParser.kt").successful)
        File(repo, "token.txt").writeText("x")
        assertFailsWith<IllegalArgumentException> { manager.stage(repo, "token.txt") }
    }

    @Test
    fun remotesWithCredentialsAreRefused() {
        assertFailsWith<IllegalArgumentException> { manager.setOrigin(repo, "https://user:pass@github.com/a/b.git") }
        assertFailsWith<IllegalArgumentException> { manager.clone("ext::sh -c id", temp.resolve("x").toFile()) }
        assertTrue(manager.setOrigin(repo, "https://github.com/a/b.git").successful)
        assertTrue(manager.setOrigin(repo, "https://github.com/a/c.git").successful)
        assertEquals("https://github.com/a/c.git", manager.overview(repo)?.remoteUrl)
    }

    private fun commandStatus(directory: File): String {
        val process = ProcessBuilder("git", "-C", directory.absolutePath, "status", "--porcelain")
            .redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0)
        return text
    }

    private fun findSystemGit(): File {
        val paths = (System.getenv("PATH") ?: "").split(File.pathSeparator)
        return paths.asSequence().map { File(it, "git") }.firstOrNull { it.isFile && it.canExecute() }
            ?: error("Git executable not found on CI host")
    }

    private fun command(directory: File, vararg args: String) {
        val result = ProcessBuilder(listOf("git", "-C", directory.absolutePath) + args)
            .redirectErrorStream(true)
            .start()
        val output = result.inputStream.bufferedReader().use { it.readText() }
        val exit = result.waitFor()
        check(exit == 0) { "Git test setup failed ($exit): $output" }
    }
}
