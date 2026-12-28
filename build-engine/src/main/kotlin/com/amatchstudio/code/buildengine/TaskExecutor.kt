package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File

data class TaskResult(
    val taskId: String,
    val succeeded: Boolean,
    val log: String,
    val status: String = if (succeeded) "RECOMPILED" else "FAILED",
    val durationMs: Long = 0L,
    val invalidation: String? = null,
)

/** Executa uma [CompileTask] de verdade, invocando a toolchain apropriada. */
interface TaskExecutor {
    fun execute(task: CompileTask): TaskResult
}

/**
 * Toolchain C/C++ via clang rodando on-device. Aceita tanto C quanto C++.
 * Para Java/Kotlin, ver JavaTaskExecutor e KotlinTaskExecutor.
 */
class CppTaskExecutor(
    private val ndkConfig: NdkConfig,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : TaskExecutor {

    override fun execute(task: CompileTask): TaskResult {
        if (task.language != Language.CPP && task.language != Language.C) {
            throw BuildEngineException(
                "CppTaskExecutor não sabe compilar '${task.language}' (tarefa '${task.id}'). " +
                    "Use JavaTaskExecutor ou KotlinTaskExecutor para essa linguagem."
            )
        }

        fun resolve(path: String): File {
            val file = File(path)
            return (if (file.isAbsolute) file else File(workingDir, path)).canonicalFile
        }
        val source = resolve(task.sourcePath)
        val output = resolve(task.outputPath)
        output.parentFile?.mkdirs()
        val dependencyFile = File(output.parentFile, output.name + ".d")
        val actualTask = task.copy(sourcePath = source.absolutePath, outputPath = output.absolutePath)
        val command = CppCompileCommandBuilder.build(actualTask, ndkConfig, dependencyFile.absolutePath)
        val sourceDirectory = source.parentFile
        val includeCandidates = cppIncludeCandidates(source, listOfNotNull(sourceDirectory))
        fun fingerprint(dependencies: List<File>): String = QBuildCompileCache(output.parentFile).fingerprint(
            signature = listOf("cpp-object-v3", ndkConfig.abi, ndkConfig.apiLevel.toString()) + command,
            inputFiles = (listOf(source, File(ndkConfig.clangPath)) + dependencies.map { dependency ->
                if (dependency.isAbsolute) dependency else File(workingDir, dependency.path)
            } + includeCandidates).distinctBy { it.absoluteFile.normalize().path },
        )
        val cache = QBuildCompileCache(output.parentFile)
        val cacheFingerprint = fingerprint(readCppDependencies(dependencyFile))
        val outputKey = "${actualTask.id}:${output.absolutePath}"
        if (cache.isTaskUpToDate(outputKey, cacheFingerprint, listOf(output, dependencyFile))) {
            return TaskResult(task.id, true, "Fonte e dependências C/C++ sem alterações; objeto reutilizado.", "UP-TO-DATE")
        }

        val invalidation = if (cache.hasTaskState(outputKey)) {
            "Fingerprint alterado: fonte, header incluído, opções ou toolchain C/C++."
        } else null
        val started = System.nanoTime()
        val result = processRunner.run(command, workingDir)
        val succeeded = result.succeeded && output.isFile
        val log = when {
            !result.succeeded -> result.stderr
            !output.isFile -> "Clang terminou sem produzir o objeto esperado: ${output.path}"
            else -> result.stdout
        }
        if (succeeded && dependencyFile.isFile) {
            cache.markTaskSuccessful(outputKey, fingerprint(readCppDependencies(dependencyFile)), listOf(output, dependencyFile))
        }
        return TaskResult(
            task.id,
            succeeded,
            log,
            if (succeeded) "RECOMPILED" else "FAILED",
            (System.nanoTime() - started) / 1_000_000,
            invalidation,
        )
    }
}

/** Executor de uma linguagem cujo toolchain nao esta instalado: falha com mensagem clara. */
class MissingToolchainExecutor(private val message: String) : TaskExecutor {
    override fun execute(task: CompileTask) = TaskResult(task.id, false, message)
}
