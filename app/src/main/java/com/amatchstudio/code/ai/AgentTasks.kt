package com.amatchstudio.code.ai

import com.amatchstudio.code.aiclient.ChatMessage
import org.json.JSONArray
import org.json.JSONObject

/**
 * A lista de tarefas do agente. Quem a escreve é o modelo: manda a lista inteira de cada vez que algo
 * muda, e só ele diz que uma tarefa está feita. A aplicação nunca marca nada por adivinhação.
 */
enum class AgentTaskStatus { PENDING, IN_PROGRESS, COMPLETED }

data class AgentTask(
    val title: String,
    /** O mesmo, dito enquanto acontece: "A compilar o projeto". */
    val doing: String = title,
    val status: AgentTaskStatus = AgentTaskStatus.PENDING,
)

enum class AgentStepState { RUNNING, WAITING_APPROVAL, DONE, FAILED }

/** Uma ação do agente, mostrada no chat por baixo do que ele disse. */
data class AgentStep(
    val tool: String,
    val detail: String,
    val state: AgentStepState,
    val output: String = "",
    val id: String = "",
)

object AgentTasks {
    const val MAX_TASKS = 20

    /** A lista que vem na resposta, ou null se a resposta não a altera. */
    fun parse(response: String): List<AgentTask>? {
        val block = AiUiPayloadParser.internalBlock(response, "qtagentplan") ?: return null
        return parseJson(block.content)
    }

    /** O mesmo a partir dos argumentos da ferramenta update_tasks. */
    fun parseJson(source: String): List<AgentTask>? {
        val json = runCatching { JSONObject(source.trim()) }.getOrNull()
            ?: runCatching { JSONObject().put("tasks", JSONArray(source.trim())) }.getOrNull()
            ?: return null
        val items = json.optJSONArray("tasks") ?: json.optJSONArray("steps") ?: return null
        var running = false
        val tasks = (0 until items.length()).mapNotNull { index ->
            val item = items.opt(index)
            val title = (if (item is JSONObject) item.optString("title").ifBlank { item.optString("content") } else item?.toString()).orEmpty().trim()
            if (title.isEmpty()) return@mapNotNull null
            val status = when ((item as? JSONObject)?.optString("status")?.lowercase()) {
                "completed", "done" -> AgentTaskStatus.COMPLETED
                // Só uma de cada vez: a segunda "em curso" ainda está por fazer.
                "in_progress", "working" -> if (running) AgentTaskStatus.PENDING else AgentTaskStatus.IN_PROGRESS.also { running = true }
                else -> AgentTaskStatus.PENDING
            }
            AgentTask(title.take(200), (item as? JSONObject)?.optString("doing")?.trim()?.take(200)?.ifBlank { null } ?: title.take(200), status)
        }.take(MAX_TASKS)
        return tasks
    }

    fun unfinished(tasks: List<AgentTask>) = tasks.any { it.status != AgentTaskStatus.COMPLETED }

    /** Como a lista é lembrada ao modelo. */
    fun describe(tasks: List<AgentTask>): String = tasks.joinToString("\n") { task ->
        val mark = when (task.status) {
            AgentTaskStatus.COMPLETED -> "[x]"
            AgentTaskStatus.IN_PROGRESS -> "[>]"
            AgentTaskStatus.PENDING -> "[ ]"
        }
        "$mark ${task.title}"
    }

    private val blocks = Regex(
        """<\s*(qt_?agent_?plan|qt_?workspace_?tool)\s*>.*?(<\s*/\s*\1\s*>|\z)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** O que o modelo disse à pessoa, sem os blocos dirigidos à aplicação. */
    fun visibleText(response: String): String = blocks.replace(response, "").trim()

    /** Um pedido de ferramenta que ficou a meio, quase sempre por falta de espaço na resposta. */
    fun hasUnfinishedCall(response: String): Boolean =
        AiUiPayloadParser.internalBlocks(response).any { it.name == "qtworkspacetool" && !it.complete }

    fun hasCall(response: String): Boolean = AiUiPayloadParser.internalBlocks(response).any { it.name == "qtworkspacetool" }

    /**
     * Encurta os resultados antigos quando a conversa cresce, para uma tarefa longa não rebentar o
     * limite do modelo. O pedido original e os resultados recentes ficam inteiros.
     */
    fun compact(conversation: MutableList<ChatMessage>, limit: Int = 180_000, keepRecent: Int = 8) {
        fun size(message: ChatMessage) = message.content.length + message.toolCalls.sumOf { it.arguments.length }
        var total = conversation.sumOf(::size)
        for (index in conversation.indices) {
            if (total <= limit || index >= conversation.size - keepRecent) return
            val message = conversation[index]
            val short = when {
                message.role == ChatMessage.TOOL && message.content.length > 700 ->
                    message.copy(content = message.content.take(500) + "\n[… encurtado; lê outra vez se precisares]")
                message.toolCalls.any { it.arguments.length > 2_000 } -> message.copy(toolCalls = message.toolCalls.map { call ->
                    if (call.arguments.length <= 2_000) call else {
                        val path = runCatching { JSONObject(call.arguments).optString("path") }.getOrDefault("")
                        call.copy(arguments = JSONObject().put("path", path).put("content", "[encurtado; já foi executado]").toString())
                    }
                })
                else -> continue
            }
            total -= size(message) - size(short)
            conversation[index] = short
        }
    }

    fun encodeTasks(tasks: List<AgentTask>) = JSONArray().apply {
        tasks.forEach { put(JSONObject().put("title", it.title).put("doing", it.doing).put("status", it.status.name)) }
    }

    fun decodeTasks(json: JSONArray?): List<AgentTask> = json.objects().map {
        AgentTask(it.optString("title"), it.optString("doing"), enumOr(it.optString("status"), AgentTaskStatus.PENDING))
    }

    fun encodeSteps(steps: List<AgentStep>) = JSONArray().apply {
        steps.forEach { put(JSONObject().put("tool", it.tool).put("detail", it.detail).put("state", it.state.name).put("output", it.output.take(4_000))) }
    }

    /** Um passo que estava a meio quando a conversa foi guardada não chegou a acabar. */
    fun decodeSteps(json: JSONArray?): List<AgentStep> = json.objects().map {
        val state = enumOr(it.optString("state"), AgentStepState.DONE)
        AgentStep(it.optString("tool"), it.optString("detail"), if (state == AgentStepState.DONE) state else AgentStepState.FAILED, it.optString("output"))
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

    private inline fun <reified T : Enum<T>> enumOr(name: String, default: T): T = enumValues<T>().firstOrNull { it.name == name } ?: default
}
