package com.amatchstudio.code.ide

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel

/** O comando `amatch` verdadeiro, numa shell real, a falar com a ponte verdadeira. */
class AgentBridgeTest {
    private val root = Files.createTempDirectory("ponte dos agentes").toFile().canonicalFile
    private val folder = File(root, "bridge").apply { mkdirs() }
    private val projects = File(root, "projects").apply { mkdirs() }
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun cleanUp() { scope.cancel(); root.deleteRecursively() }

    private fun amatch(directory: File, vararg arguments: String): Pair<Int, String> {
        val script = File(root, "amatch").apply { writeText(AgentBridge.script(folder.path, "/bin/sh")); setExecutable(true) }
        val process = ProcessBuilder(listOf(script.path) + arguments).directory(directory).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor(30, TimeUnit.SECONDS)
        return process.exitValue() to text
    }

    @Test
    fun argumentsOutputAndExitCodeMakeTheRoundTrip() {
        AgentBridge(folder, projects).start(scope) { call -> BridgeReply(call.directory.path + "|" + call.arguments.joinToString("|"), 3) }
        Thread.sleep(300)
        val directory = File(projects, "My App").apply { mkdirs() }
        assertEquals(3 to "${directory.path}|notify|it's \"ok\" \$HOME|duas\nlinhas\n", amatch(directory, "notify", "it's \"ok\" \$HOME", "duas\nlinhas"))
        assertEquals(3 to "${directory.path}|help\n", amatch(directory))
        assertEquals(emptyList(), folder.list()!!.toList())
    }

    @Test
    fun anErrorInTheAppReachesTheAgent() {
        AgentBridge(folder, projects).start(scope) { error("disco cheio") }
        Thread.sleep(300)
        assertEquals(1 to "Erro: disco cheio\n", amatch(projects, "build"))
    }

    @Test
    fun aClosedAppIsSaidInsteadOfWaitingForever() {
        folder.deleteRecursively()
        val (code, text) = amatch(projects, "info")
        assertEquals(69, code)
        assertContains(text, "não está a responder")
    }

    @Test
    fun pathsInsideUbuntuBecomePhonePaths() {
        val bridge = AgentBridge(folder, projects)
        assertEquals(File(projects, "App/src"), bridge.hostPath("/projects/App/src", "/x"))
        assertEquals(File("/x/src"), bridge.hostPath("/workspace/src", "/x"))
        assertEquals(File("/storage/emulated/0/Download"), bridge.hostPath("/sdcard/Download", ""))
        val source = File(projects, "App/src/kotlin").apply { mkdirs() }
        assertEquals("App", AgentBridge.projectOf(source, projects)?.name)
        assertNull(AgentBridge.projectOf(projects, projects))
        assertNull(AgentBridge.projectOf(root, projects))
    }

    @Test
    fun theBriefingKeepsWhatTheAgentAlreadyHad() {
        val first = AgentBriefing.merge("# As minhas regras\n", AgentBriefing.text(true, null))
        assertContains(first, "# As minhas regras\n\n<!-- AMATCH")
        assertContains(first, "amatch install")
        val second = AgentBriefing.merge(first + "\nmais uma\n", AgentBriefing.text(true, "ana"))
        assertContains(second, "conta ana ligada")
        assertContains(second, "mais uma")
        assertEquals(1, Regex("# Onde estás").findAll(second).count())
    }
}
