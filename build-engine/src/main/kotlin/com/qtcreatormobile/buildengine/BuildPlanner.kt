package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
import com.qtcreatormobile.projectmodel.Target

/** Uma unidade de compilacao: um arquivo fonte que produz um artefato intermediario. */
data class CompileTask(
    val id: String,
    val language: Language,
    val sourcePath: String,
    val outputPath: String,
    val dependsOn: Set<String> = emptySet(),
)

/** Uma unidade de link nativo: combina apenas objetos C/C++ num binario ou biblioteca. */
data class LinkTask(
    val id: String,
    val targetId: String,
    val inputTaskIds: Set<String>,
    val outputPath: String,
)

/** Grafo de tarefas com validacao de dependencias e ordenacao topologica. */
data class TaskGraph(
    val compileTasks: List<CompileTask>,
    val linkTasks: List<LinkTask>,
) {
    fun executionOrder(): List<String> {
        val allTasks: Map<String, Set<String>> = buildMap {
            compileTasks.forEach { put(it.id, it.dependsOn) }
            linkTasks.forEach { put(it.id, it.inputTaskIds) }
        }
        if (allTasks.size != compileTasks.size + linkTasks.size) {
            throw BuildEngineException("O grafo contem IDs de tarefas duplicados.")
        }

        val visited = mutableSetOf<String>()
        val order = mutableListOf<String>()
        val visiting = mutableSetOf<String>()

        fun visit(taskId: String) {
            if (taskId in visited) return
            if (taskId in visiting) {
                throw BuildEngineException("Dependencia ciclica detectada envolvendo a tarefa '$taskId'.")
            }
            val dependencies = allTasks[taskId]
                ?: throw BuildEngineException("A tarefa '$taskId' nao existe no grafo.")
            visiting += taskId
            dependencies.forEach { dep ->
                if (dep !in allTasks) {
                    throw BuildEngineException("A tarefa '$taskId' depende da tarefa inexistente '$dep'.")
                }
                visit(dep)
            }
            visiting -= taskId
            visited += taskId
            order += taskId
        }

        allTasks.keys.forEach { visit(it) }
        return order
    }
}

class BuildEngineException(message: String) : Exception(message)

/**
 * Gera tarefas por fonte. O link nativo so existe quando ha fontes C/C++;
 * fontes Java/Kotlin nunca entram como entradas do linker nativo.
 */
object BuildPlanner {

    fun plan(target: Target, buildDir: String = "build"): TaskGraph {
        val compileTasks = mutableListOf<CompileTask>()

        target.sources.c.forEach { src ->
            compileTasks += CompileTask(
                id = "compile:${target.id}:$src",
                language = Language.C,
                sourcePath = src,
                outputPath = objectFileFor(buildDir, target.id, src),
            )
        }
        target.sources.cpp.forEach { src ->
            compileTasks += CompileTask(
                id = "compile:${target.id}:$src",
                language = Language.CPP,
                sourcePath = src,
                outputPath = objectFileFor(buildDir, target.id, src),
            )
        }
        target.sources.kotlin.forEach { src ->
            compileTasks += CompileTask(
                id = "compile:${target.id}:$src",
                language = Language.KOTLIN,
                sourcePath = src,
                outputPath = classFileFor(buildDir, target.id, src),
            )
        }
        target.sources.java.forEach { src ->
            compileTasks += CompileTask(
                id = "compile:${target.id}:$src",
                language = Language.JAVA,
                sourcePath = src,
                outputPath = classFileFor(buildDir, target.id, src),
            )
        }

        val nativeTaskIds = compileTasks
            .filter { it.language == Language.C || it.language == Language.CPP }
            .map { it.id }
            .toSet()
        val linkTasks = if (nativeTaskIds.isEmpty()) {
            emptyList()
        } else {
            listOf(
                LinkTask(
                    id = "link:${target.id}",
                    targetId = target.id,
                    inputTaskIds = nativeTaskIds,
                    outputPath = "$buildDir/${target.id}/lib/lib${target.id}.so",
                )
            )
        }

        return TaskGraph(compileTasks = compileTasks, linkTasks = linkTasks)
    }

    private fun outputStem(source: String): String =
        "${source.substringAfterLast('/').substringBeforeLast('.')}-${source.hashCode().toUInt().toString(16)}"

    private fun objectFileFor(buildDir: String, targetId: String, source: String): String =
        "$buildDir/$targetId/obj/${outputStem(source)}.o"

    private fun classFileFor(buildDir: String, targetId: String, source: String): String =
        "$buildDir/$targetId/classes/${outputStem(source)}.class"
}
