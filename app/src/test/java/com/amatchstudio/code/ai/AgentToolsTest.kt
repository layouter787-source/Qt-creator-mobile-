package com.amatchstudio.code.ai

import com.amatchstudio.code.aiclient.ChatMessage
import com.amatchstudio.code.aiclient.ToolCall
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentToolsTest {
    private fun <T> inProject(block: (File) -> T): T {
        val root = Files.createTempDirectory("agent-tools").toFile().canonicalFile
        try { return block(root) } finally { root.deleteRecursively() }
    }

    @Test
    fun `planning offers nothing that changes the project`() {
        val names = AgentTools.available(hasProject = true, isProjectsRoot = false, mode = AgentMode.PLAN, github = false).map { it.name }
        assertTrue("read_file" in names && "update_tasks" in names)
        assertTrue(names.none { it in setOf("edit_file", "write_file", "delete_path", "move_path", "run_terminal_command", "build_project") })
        val all = AgentTools.available(true, false, AgentMode.ASK, true)
        assertTrue("edit_file" in all.map { it.name })
        assertEquals(all.size, all.map { it.name }.toSet().size)
        all.forEach { JSONObject(it.parameters).getJSONObject("properties") }
    }

    @Test
    fun `edits need one exact match and keep windows line endings`() {
        assertEquals("a\r\nX\r\nY\r\nc", AgentTools.edit("a\r\nb\r\nc", "b\n", "X\nY\n", false).content)
        assertNotNull(AgentTools.edit("a a", "a", "b", false).error)
        assertEquals("b b", AgentTools.edit("a a", "a", "b", true).content)
        assertNotNull(AgentTools.edit("a", "z", "b", false).error)
    }

    @Test
    fun `diff shows only what changed with a little context`() {
        val before = (1..20).joinToString("\n") { "linha $it" }
        val diff = AgentTools.diff(before, before.replace("linha 10", "nova")).lines()
        assertEquals(listOf("- linha 10"), diff.filter { it.startsWith("- ") })
        assertEquals(listOf("+ nova"), diff.filter { it.startsWith("+ ") })
        assertTrue("  linha 7" in diff && "  linha 13" in diff && "  linha 5" !in diff)
        assertEquals("+ a", AgentTools.diff("", "a"))
    }

    @Test
    fun `globs match in the root and in folders`() {
        val any = AgentTools.globMatcher("**/*.kt")
        assertTrue(any("Main.kt") && any("app/src/Main.kt"))
        assertFalse(any("Main.java"))
        assertTrue(AgentTools.globMatcher("*.kt")("app/src/Main.kt"))
        assertTrue(AgentTools.globMatcher("app/**/Main.kt")("app/Main.kt"))
    }

    @Test
    fun `search gives numbered lines with context and accepts broken expressions`() = inProject { root ->
        val file = File(root, "A.kt").apply { writeText("um\ndois(\ntrês\n") }
        assertEquals("A.kt:2: dois(", AgentTools.search(root, listOf(file), "dois(", 0, false, { it }).text)
        assertEquals("A.kt-1- um\nA.kt:2: dois(\nA.kt-3- três", AgentTools.search(root, listOf(file), "DOIS", 1, false, { it }).text)
        assertEquals(0, AgentTools.search(root, listOf(file), "DOIS", 1, true, { it }).hits)
    }

    @Test
    fun `an interface can only open files of its project`() = inProject { root ->
        val project = File(root, "p").apply { mkdirs() }
        File(project, "A.kt").writeText("x"); File(root, "fora.kt").writeText("x"); File(project, ".env").writeText("x")
        assertEquals("A.kt", AgentTools.projectFile(project, "A.kt:12")?.name)
        assertNull(AgentTools.projectFile(project, "../fora.kt"))
        assertNull(AgentTools.projectFile(project, ".env"))
        assertNull(AgentTools.projectFile(project, "nada.kt"))
    }

    @Test
    fun `secrets are hidden and code about them is not`() {
        assertFalse(AgentTools.isSensitive("Tokenizer.kt"))
        assertTrue(AgentTools.isSensitive("release.jks") && AgentTools.isSensitive(".env.local"))
        assertEquals("val token = readToken()", AgentTools.redact("val token = readToken()"))
        assertFalse("hunter2hunter2" in AgentTools.redact("password=\"hunter2hunter2\""))
    }

    @Test
    fun `text protocol and native calls meet in the same form`() {
        val calls = AgentTools.textCalls("Vou ver.\n<qt_workspace_tool>{\"name\":\"read_file\",\"path\":\"A.kt\"}</qt_workspace_tool>", 5)
        assertEquals("read_file", calls.single().name)
        assertEquals("A.kt", JSONObject(calls.single().arguments).getString("path"))
        val flat = AgentTools.flatten(listOf(ChatMessage(ChatMessage.USER, "x"), ChatMessage(ChatMessage.ASSISTANT, "", calls), ChatMessage(ChatMessage.TOOL, "a", toolCallId = "1"), ChatMessage(ChatMessage.TOOL, "b", toolCallId = "2")))
        assertEquals(listOf("user", "assistant", "user"), flat.map { it.role })
        assertTrue(flat.none { it.toolCalls.isNotEmpty() || it.toolCallId != null })
    }

    @Test
    fun `long output keeps its beginning and its end`() {
        val out = AgentTools.CommandOutput(head = 10, tail = 20)
        repeat(100) { out.append("linha$it\n") }
        out.append("ERRO FINAL")
        assertTrue(out.text().startsWith("linha0") && out.text().endsWith("ERRO FINAL") && "omitidos" in out.text())
        assertEquals("FINAL", out.tail(5))
    }

    @Test
    fun `only one task runs and compaction keeps the request and recent results`() {
        val tasks = AgentTasks.parseJson("""{"tasks":[{"title":"A","status":"in_progress"},{"title":"B","status":"in_progress"},{"title":"C","status":"completed"}]}""")!!
        assertEquals(listOf(AgentTaskStatus.IN_PROGRESS, AgentTaskStatus.PENDING, AgentTaskStatus.COMPLETED), tasks.map { it.status })
        assertNull(AgentTasks.parseJson("nada"))
        val big = "x".repeat(5_000)
        val talk = (listOf(ChatMessage(ChatMessage.USER, big)) + List(10) { ChatMessage(ChatMessage.TOOL, big, toolCallId = "$it") } +
            ChatMessage(ChatMessage.ASSISTANT, "", listOf(ToolCall("z", "write_file", "{}")))).toMutableList()
        AgentTasks.compact(talk, limit = 1_000, keepRecent = 3)
        assertEquals(big, talk.first().content)
        assertTrue(talk[1].content.length < 700)
        assertEquals(big, talk[talk.size - 2].content)
    }

    @Test
    fun `every interface example in the guide compiles and reacts`() {
        AgentUiGuide.EXAMPLES.forEach { example ->
            val block = AiUiPayloadParser.segments("antes\n$example\ndepois").also { segments ->
                assertEquals(listOf("antes", "", "depois"), segments.map { it.text.trim() }.let { if (it.size == 2) listOf(it[0], "", it[1]) else it })
            }.flatMap { it.qdlContent }.single()
            val session = com.amatchstudio.code.iui.QdlSession(object : com.amatchstudio.code.iui.QdlHost {
                override fun issueNewTurn(text: String) = Unit
                override fun copy(text: String) = Unit
                override fun insert(text: String) = Unit
                override fun openUrl(url: String) = Unit
            })
            session.update(block.source, true)
            val document = session.resolve()
            assertTrue(document.nodes.isNotEmpty())
            assertTrue(document.diagnostics.isEmpty(), document.diagnostics.toString())
        }
    }

    @Test
    fun `interactive state survives being saved`() {
        val json = JSONObject().put("0", JSONObject().put("n", 3).put("s", "x").put("l", listOf("a", "b"))).toString()
        assertEquals(mapOf("n" to 3.0, "s" to "x", "l" to listOf("a", "b")), AiUiPayloadParser.savedState(json, 0))
        assertTrue(AiUiPayloadParser.savedState(json, 1).isEmpty() && AiUiPayloadParser.savedState("", 0).isEmpty())
    }
}
