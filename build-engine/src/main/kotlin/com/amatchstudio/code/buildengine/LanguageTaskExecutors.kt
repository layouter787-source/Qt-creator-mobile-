package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File

class JavaTaskExecutor(
    private val config: JavaToolchainConfig,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : TaskExecutor {

    private var projectCompiled = false

    @Synchronized
    override fun execute(task: CompileTask): TaskResult {
        if (task.language != Language.JAVA) {
            throw BuildEngineException(
                "JavaTaskExecutor nao sabe compilar '${task.language}' (tarefa '${task.id}')."
            )
        }

        if (config.projectSources.isNotEmpty() && projectCompiled) return TaskResult(task.id, true, "Incluído na compilação conjunta Java.")
        val sources = config.projectSources.ifEmpty { listOf(task.sourcePath) }
        val command = JavaCompileCommandBuilder.build(task, config, sources)
        File(config.classOutputDir?.takeIf { it.isNotBlank() } ?: File(task.outputPath).parentFile?.path ?: ".").mkdirs()

        val result = processRunner.run(command, workingDir)
        if (result.succeeded && config.projectSources.isNotEmpty()) projectCompiled = true

        return TaskResult(
            taskId = task.id,
            succeeded = result.succeeded,
            log = if (result.succeeded) result.stdout else result.stderr,
        )
    }
}

/**
 * O compilador Kotlin e iniciado pelo java Android, sem depender do script shell
 * bin/kotlinc nem de JAVA_HOME ser interpretado pelo ambiente do processo.
 */
class KotlinTaskExecutor(
    private val config: KotlinToolchainConfig,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : TaskExecutor {

    private var projectCompiled = false

    @Synchronized
    override fun execute(task: CompileTask): TaskResult {
        if (task.language != Language.KOTLIN) {
            throw BuildEngineException(
                "KotlinTaskExecutor nao sabe compilar '${task.language}' (tarefa '${task.id}')."
            )
        }

        if (config.projectSources.isNotEmpty() && projectCompiled) return TaskResult(task.id, true, "Incluído na compilação conjunta Kotlin.")
        val sources = config.projectSources.ifEmpty { listOf(task.sourcePath) }
        val command = KotlinCompileCommandBuilder.build(task, config, sources)
        File(config.classOutputDir?.takeIf { it.isNotBlank() } ?: File(task.outputPath).parentFile?.path ?: ".").mkdirs()

        val result = processRunner.run(command, workingDir)
        if (result.succeeded && config.projectSources.isNotEmpty()) projectCompiled = true

        return TaskResult(
            taskId = task.id,
            succeeded = result.succeeded,
            log = if (result.succeeded) result.stdout else result.stderr,
        )
    }
}

/** Encaminha cada [CompileTask] para o executor da linguagem certa. */
class CompositeTaskExecutor(
    private val cppExecutor: TaskExecutor,
    private val javaExecutor: TaskExecutor,
    private val kotlinExecutor: TaskExecutor,
) : TaskExecutor {

    override fun execute(task: CompileTask): TaskResult = when (task.language) {
        Language.C, Language.CPP -> cppExecutor.execute(task)
        Language.JAVA -> javaExecutor.execute(task)
        Language.KOTLIN -> kotlinExecutor.execute(task)
    }
}
