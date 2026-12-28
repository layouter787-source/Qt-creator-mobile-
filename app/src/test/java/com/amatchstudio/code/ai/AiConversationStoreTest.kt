package com.amatchstudio.code.ai

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiConversationStoreTest {
    private fun withStore(block: (AiConversationStore, File) -> Unit) {
        val root = Files.createTempDirectory("amatch-ai-conversations-test").toFile()
        try {
            block(AiConversationStore(File(root, "private")), root)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `round trips messages and attachment metadata`() = withStore { store, root ->
        val projectId = store.projectId(File(root, "project"))
        val record = AiConversationRecord(
            id = "conversation-1",
            projectId = projectId,
            title = "Inspecionar relatório",
            createdAt = 10L,
            updatedAt = 20L,
            messages = listOf(
                UiMessage(1L, "user", "Resume este documento", listOf(AiAttachmentMetadata("relatorio.pdf", "PDF", 4096L))),
                UiMessage(2L, "assistant", "O documento descreve o projeto.", steps = listOf(AgentStep("read_file", "A.kt", AgentStepState.DONE, "1 linha")), uiState = """{"0":{"n":3}}"""),
            ),
            sessionStatus = "saved",
            tasks = listOf(AgentTask("Ler", "A ler", AgentTaskStatus.COMPLETED)),
        )

        store.save(record)

        assertEquals(record, store.load(projectId, record.id))
        assertEquals(record.summary(), store.list(projectId).single())
    }

    @Test
    fun `lists conversations newest first and keeps projects isolated`() = withStore { store, root ->
        val firstProject = store.projectId(File(root, "project-a"))
        val otherProject = store.projectId(File(root, "project-b"))
        val older = AiConversationRecord("older", firstProject, "Antiga", 1L, 10L, listOf(UiMessage(1, "user", "A")))
        val newer = AiConversationRecord("newer", firstProject, "Recente", 2L, 30L, listOf(UiMessage(2, "user", "B")))

        store.save(older)
        store.save(newer)

        assertEquals(listOf("newer", "older"), store.list(firstProject).map(AiConversationSummary::id))
        assertTrue(store.list(otherProject).isEmpty())
        assertNull(store.load(otherProject, older.id))
    }

    @Test
    fun `a deleted conversation cannot be recreated by a delayed save`() = withStore { store, root ->
        val projectId = store.projectId(File(root, "project"))
        val record = AiConversationRecord("deleted", projectId, "Apagar", 1L, 2L, listOf(UiMessage(1, "user", "Apagar")))
        store.save(record)

        assertTrue(store.delete(projectId, record.id))
        store.save(record)

        assertNull(store.load(projectId, record.id))
        assertTrue(store.list(projectId).isEmpty())
    }

    @Test
    fun `concurrent saves keep the conversation atomically readable`() = withStore { store, root ->
        val projectId = store.projectId(File(root, "project"))
        val pool = Executors.newFixedThreadPool(4)
        try {
            val writes = (0 until 4).map { writer ->
                pool.submit(Runnable {
                    repeat(25) { iteration ->
                        val record = AiConversationRecord(
                            id = "shared",
                            projectId = projectId,
                            title = "Concorrente",
                            createdAt = 1L,
                            updatedAt = (writer * 25 + iteration + 1).toLong(),
                            messages = listOf(UiMessage(1L, "user", "writer-$writer-$iteration")),
                        )
                        store.save(record)
                    }
                })
            }
            writes.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        val restored = store.load(projectId, "shared")
        assertTrue(restored?.messages?.singleOrNull()?.text?.startsWith("writer-") == true)
        assertEquals(listOf("shared"), store.list(projectId).map(AiConversationSummary::id))
    }

    @Test
    fun `a corrupt history file does not hide valid conversations`() = withStore { store, root ->
        val projectId = store.projectId(File(root, "project"))
        val valid = AiConversationRecord("valid", projectId, "Válida", 1L, 2L, listOf(UiMessage(1, "user", "Olá")))
        store.save(valid)
        File(File(root, "private/$projectId"), "broken.json").writeText("{ JSON incompleto")

        assertEquals(listOf("valid"), store.list(projectId).map(AiConversationSummary::id))
        assertEquals(valid, store.load(projectId, "valid"))
    }
}
