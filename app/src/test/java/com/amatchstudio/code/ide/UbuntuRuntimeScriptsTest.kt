package com.amatchstudio.code.ide

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Executa os scripts gerados numa shell real, com um proot falso que mostra os argumentos recebidos. */
class UbuntuRuntimeScriptsTest {
    private val root = Files.createTempDirectory("ubuntu scripts' test").toFile()

    @AfterTest
    fun cleanUp() { root.deleteRecursively() }

    private fun dir(name: String) = File(root, name).apply { mkdirs() }

    private fun run(workspace: File, vararg arguments: String): List<String> {
        val proot = File(root, "proot").apply {
            writeText("#!/bin/sh\nprintf 'arg=%s\\n' \"\$@\"\n")
            setExecutable(true)
        }
        val launcher = File(root, "ubuntu").apply {
            writeText(
                UbuntuRuntimeScripts.launcher(
                    UbuntuRuntimeScripts.Paths(
                        rootfs = dir("rootfs").path, prefix = dir("usr").path, proot = proot.path,
                        projects = dir("projects").path, temporary = File(root, "tmp").path, bridge = dir("bridge").path, shell = "/bin/sh",
                    ),
                ),
            )
            setExecutable(true)
        }
        val process = ProcessBuilder(listOf(launcher.path) + arguments).directory(workspace)
            .redirectErrorStream(true).also { it.environment()["PWD"] = workspace.path }.start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
        return output.lines().filter { it.startsWith("arg=") }.map { it.removePrefix("arg=") }
    }

    @Test
    fun interactiveLauncherReachesBash() {
        val arguments = run(dir("projects"))
        assertEquals(listOf("/bin/bash", "--login"), arguments.takeLast(2))
        assertContains(arguments, "TERM_PROGRAM=AMATCH STUDIO CODE")
        assertEquals("/projects", arguments[arguments.indexOf("-w") + 1])
        assertFalse(arguments.any { '$' in it }, arguments.joinToString("\n"))
    }

    @Test
    fun commandsKeepTheirArgumentsAndTheProjectPath() {
        val project = dir("projects/My App")
        val arguments = run(project, "claude", "-p", "it's \"ok\" \$HOME")
        assertEquals(listOf("claude", "-p", "it's \"ok\" \$HOME"), arguments.takeLast(3))
        assertEquals("/projects/My App", arguments[arguments.indexOf("-w") + 1])
    }

    @Test
    fun foldersOutsideProjectsUseWorkspace() {
        val arguments = run(dir("elsewhere"), "pwd")
        assertEquals("/workspace", arguments[arguments.indexOf("-w") + 1])
    }

    @Test
    fun bashrcBlockIsReplacedAndUserLinesSurvive() {
        val old = "alias mine='ls'\n# >>> AMATCH STUDIO CODE SHELL INTEGRATION >>>\nold\n" +
            "# <<< AMATCH STUDIO CODE SHELL INTEGRATION <<<\nexport KEEP=1\n"
        val once = UbuntuRuntimeScripts.mergeBashrc(old)
        assertContains(once, "alias mine='ls'")
        assertContains(once, "export KEEP=1")
        assertFalse(once.contains("\nold\n"))
        assertEquals(once, UbuntuRuntimeScripts.mergeBashrc(once))
    }

    @Test
    fun interactiveBashEmitsShellIntegration() {
        val home = dir("home")
        File(home, ".bashrc").writeText(UbuntuRuntimeScripts.mergeBashrc(""))
        val process = ProcessBuilder("bash", "--rcfile", File(home, ".bashrc").path, "-i").redirectErrorStream(true)
            .also { it.environment()["TERM_PROGRAM"] = "AMATCH STUDIO CODE"; it.environment()["HOME"] = home.path }
            .start()
        process.outputStream.use { it.write("false\nexit\n".toByteArray()) }
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        assertContains(output, "\u001b]633;C\u0007")
        assertContains(output, "\u001b]633;D;1\u0007")
        assertContains(output, "]633;P;Cwd=")
    }

    @Test
    fun everyShellFileParses() {
        UbuntuRuntimeScripts.systemFiles().filterValues { it.second }.forEach { (name, file) ->
            val script = File(root, "check.sh").apply { writeText(file.first) }
            assertEquals(0, ProcessBuilder("sh", "-n", script.path).start().waitFor(), name)
        }
        assertTrue(UbuntuRuntimeScripts.fakeProcFiles(8).getValue("stat").contains("cpu7 "))
    }

    private fun sudo(vararg arguments: String): Pair<Int, String> {
        val script = File(root, "sudo").apply { writeText(UbuntuRuntimeScripts.systemFiles().getValue("usr/local/bin/sudo").first) }
        val process = ProcessBuilder(listOf("sh", script.path) + arguments).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText().trim()
        return process.waitFor() to output
    }

    @Test
    fun sudoRunsTheCommandAndDropsItsOwnOptions() {
        assertEquals(0 to "a b", sudo("echo", "a b"))
        assertEquals(0 to "-n", sudo("-E", "-u", "root", "printf", "%s", "-n"))
        assertEquals(0 to "1", sudo("X=1", "printenv", "X"))
        assertEquals(3, sudo("--", "sh", "-c", "exit 3").first)
        assertEquals(0, sudo("-v").first)
        assertEquals(1, sudo().first)
    }

    private fun codex(vararg arguments: String, config: String? = null): List<String> {
        val bin = dir("codex-bin")
        File(bin, "codex").apply { writeText("#!/bin/sh\nprintf '%s\\n' \"\$@\"\n"); setExecutable(true) }
        val home = dir("codex-home")
        File(home, "config.toml").apply { if (config == null) delete() else writeText(config) }
        val script = File(root, "codex.sh").apply {
            writeText(UbuntuRuntimeScripts.systemFiles().getValue(UbuntuRuntimeScripts.CODEX_WRAPPER).first)
        }
        val process = ProcessBuilder(listOf("sh", script.path) + arguments).directory(dir("My App")).redirectErrorStream(true)
            .also { it.environment()["PATH"] = bin.path + ":" + System.getenv("PATH"); it.environment()["CODEX_HOME"] = home.path }.start()
        return process.inputStream.bufferedReader().readText().trim().lines().filter { it.isNotEmpty() }.also { process.waitFor() }
    }

    @Test
    fun codexRunsWithoutBubblewrapOnlyWhenItAsksFirst() {
        val folder = dir("My App").canonicalPath
        val safe = listOf(
            "-C", folder, "-c", "sandbox_mode=\"danger-full-access\"",
            "-c", "projects={\"$folder\"={trust_level=\"untrusted\"}}",
        )
        assertEquals(safe, codex())
        assertEquals(safe + "cria uma app", codex("cria uma app"))
        assertEquals(safe + "oi", codex("oi")) // uma só palavra também é um pedido
        assertEquals(safe + listOf("-m", "gpt-5", "oi"), codex("-m", "gpt-5", "oi"))
        assertEquals(safe + listOf("resume", "--last"), codex("resume", "--last"))
        assertEquals(safe, codex(config = "model = \"x\"\n"))
        // Sem ninguém para responder, ou com permissões escolhidas pela pessoa, nada muda.
        assertEquals(listOf("exec", "faz isto"), codex("exec", "faz isto"))
        assertEquals(listOf("--json", "exec", "faz isto"), codex("--json", "exec", "faz isto"))
        assertEquals(listOf("login"), codex("login"))
        assertEquals(listOf("mcp", "list"), codex("mcp", "list"))
        assertEquals(listOf("-s", "read-only"), codex("-s", "read-only"))
        assertEquals(emptyList(), codex(config = "sandbox_mode = \"read-only\"\n"))
    }

    @Test
    fun dnsKeepsAPublicServerWithinTheThreeGlibcReads() {
        val lines = UbuntuAndroidInstaller.resolvConf(listOf("10.0.0.1", "10.0.0.2", "10.0.0.3")).lines()
        assertEquals(listOf("nameserver 10.0.0.1", "nameserver 10.0.0.2", "nameserver 1.1.1.1"), lines.take(3))
        assertEquals(listOf("nameserver 1.1.1.1", "nameserver 8.8.8.8"), UbuntuAndroidInstaller.resolvConf(emptyList()).lines().take(2))
    }
}
