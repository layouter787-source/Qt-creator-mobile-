package com.qtcreatormobile.app.ide

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
