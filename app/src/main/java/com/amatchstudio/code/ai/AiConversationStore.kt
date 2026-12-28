package com.amatchstudio.code.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class AiAttachmentMetadata(
    val name: String,
    val kind: String = "file",
    val size: Long? = null,
)

data class AiConversationSummary(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
)

data class AiConversationRecord(
    val id: String,
    val projectId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messages: List<UiMessage>,
    val sessionStatus: String = "saved",
    val tasks: List<AgentTask> = emptyList(),
) {
    fun summary() = AiConversationSummary(id, title, createdAt, updatedAt, messages.size)
}

/** Private, per-project chat archive. Each conversation is atomically replaced as one file. */
class AiConversationStore(private val directory: File) {
    private val deletedRecords = mutableSetOf<Pair<String, String>>()

    constructor(context: Context) : this(File(context.filesDir, "ai-conversations"))

    fun projectId(root: File?): String {
        val identity = root?.canonicalFile?.absolutePath ?: "amatch:global-terminal"
        return sha256(identity.toByteArray(StandardCharsets.UTF_8))
    }

    @Synchronized
    fun save(record: AiConversationRecord) {
        if (record.messages.isEmpty() || (record.projectId to record.id) in deletedRecords) return
        val folder = projectDirectory(record.projectId)
        if (!folder.exists() && !folder.mkdirs()) throw IllegalStateException("Não foi possível criar o arquivo privado de conversas.")
        val destination = File(folder, "${safeId(record.id)}.json")
        val temporary = File(folder, ".${safeId(record.id)}.${Thread.currentThread().id}.tmp")
        val json = encode(record)
        try {
            temporary.writeText(json.toString(), Charsets.UTF_8)
            try {
                Files.move(
                    temporary.toPath(), destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun list(projectId: String): List<AiConversationSummary> = projectDirectory(projectId)
        .listFiles { file -> file.isFile && file.extension == "json" }
        .orEmpty()
        .mapNotNull { file -> runCatching { decode(file.readText(Charsets.UTF_8)) }.getOrNull() }
        .filter { it.projectId == projectId }
        .filterNot { (projectId to it.id) in deletedRecords }
        .map(AiConversationRecord::summary)
        .sortedByDescending(AiConversationSummary::updatedAt)

    @Synchronized
    fun load(projectId: String, id: String): AiConversationRecord? {
        if ((projectId to id) in deletedRecords) return null
        val file = File(projectDirectory(projectId), "${safeId(id)}.json")
        return runCatching { if (file.isFile) decode(file.readText(Charsets.UTF_8)) else null }.getOrNull()
            ?.takeIf { it.projectId == projectId && it.id == id }
    }

    @Synchronized
    fun delete(projectId: String, id: String): Boolean {
        deletedRecords += projectId to id
        return File(projectDirectory(projectId), "${safeId(id)}.json").let { !it.exists() || it.delete() }
    }

    private fun projectDirectory(projectId: String) = File(directory, safeId(projectId))

    private fun encode(record: AiConversationRecord): JSONObject = JSONObject().apply {
        put("version", 1)
        put("id", record.id)
        put("projectId", record.projectId)
        put("title", record.title)
        put("createdAt", record.createdAt)
        put("updatedAt", record.updatedAt)
        put("sessionStatus", record.sessionStatus)
        if (record.tasks.isNotEmpty()) put("tasks", AgentTasks.encodeTasks(record.tasks))
        put("messages", JSONArray().apply {
            record.messages.forEach { message ->
                put(JSONObject().apply {
                    put("id", message.id)
                    put("role", message.role)
                    put("text", message.text)
                    if (message.steps.isNotEmpty()) put("steps", AgentTasks.encodeSteps(message.steps))
                    if (message.uiState.isNotBlank()) put("uiState", message.uiState)
                    put("attachments", JSONArray().apply {
                        message.attachments.forEach { attachment ->
                            put(JSONObject().apply {
                                put("name", attachment.name)
                                put("kind", attachment.kind)
                                attachment.size?.let { put("size", it) }
                            })
                        }
                    })
                })
            }
        })
    }

    private fun decode(source: String): AiConversationRecord {
        val json = JSONObject(source)
        require(json.optInt("version", 1) == 1) { "Versão de conversa não suportada." }
        val messagesJson = json.getJSONArray("messages")
        val messages = (0 until messagesJson.length()).mapNotNull { index ->
            val item = messagesJson.optJSONObject(index) ?: return@mapNotNull null
            val attachments = item.optJSONArray("attachments") ?: JSONArray()
            UiMessage(
                id = item.optLong("id"),
                role = item.optString("role"),
                text = item.optString("text"),
                uiState = item.optString("uiState"),
                steps = AgentTasks.decodeSteps(item.optJSONArray("steps")),
                attachments = (0 until attachments.length()).mapNotNull { attachmentIndex ->
                    val attachment = attachments.optJSONObject(attachmentIndex) ?: return@mapNotNull null
                    AiAttachmentMetadata(
                        name = attachment.optString("name"),
                        kind = attachment.optString("kind", "file"),
                        size = if (attachment.has("size")) attachment.optLong("size") else null,
                    )
                },
            )
        }
        return AiConversationRecord(
            id = json.getString("id"),
            projectId = json.getString("projectId"),
            title = json.optString("title", "Conversa"),
            createdAt = json.optLong("createdAt"),
            updatedAt = json.optLong("updatedAt"),
            messages = messages,
            sessionStatus = json.optString("sessionStatus", "saved"),
            tasks = AgentTasks.decodeTasks(json.optJSONArray("tasks")),
        )
    }

    private fun safeId(value: String) = value.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(96)
        .ifBlank { sha256(value.toByteArray(StandardCharsets.UTF_8)) }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
