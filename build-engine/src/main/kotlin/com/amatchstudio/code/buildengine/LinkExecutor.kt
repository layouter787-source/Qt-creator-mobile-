package com.amatchstudio.code.buildengine

import java.io.File

/** Executa uma [LinkTask] de verdade: junta os .o (ja compilados) num .so. */
interface LinkExecutor {
    fun execute(linkTask: LinkTask, graph: TaskGraph): TaskResult
}

/**
 * Implementacao C/C++: resolve, a partir do [TaskGraph], quais [CompileTask]
 * alimentam esta [LinkTask] e usa os `outputPath` delas (os `.o`) como entrada.
 */
class CppLinkExecutor(
    private val ndkConfig: NdkConfig,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : LinkExecutor {

    override fun execute(linkTask: LinkTask, graph: TaskGraph): TaskResult {
        val objectFiles = graph.compileTasks
            .filter { it.id in linkTask.inputTaskIds && (it.language == com.amatchstudio.code.projectmodel.Language.C || it.language == com.amatchstudio.code.projectmodel.Language.CPP) }
            .map { it.outputPath }

        if (objectFiles.isEmpty()) {
            throw BuildEngineException(
                "LinkTask '${linkTask.id}' nao encontrou nenhum CompileTask correspondente no TaskGraph."
            )
        }

        val command = CppLinkCommandBuilder.build(linkTask, objectFiles, ndkConfig)
        File(linkTask.outputPath).parentFile?.mkdirs()
        val library = File(linkTask.outputPath).let { if (it.isAbsolute) it else File(workingDir, it.path) }.canonicalFile
        val inputFiles = objectFiles.map { path ->
            val file = File(path)
            if (file.isAbsolute) file else File(workingDir, path)
        } + listOf(
            File(ndkConfig.clangPath),
            File(ndkConfig.sysrootPath, "usr/lib/${ndkConfig.abi}"),
        )
        val cache = QBuildCompileCache(File(workingDir, ".amatch/build-cache"))
        val fingerprint = cache.fingerprint(
            signature = listOf("cpp-link-v2", ndkConfig.abi, ndkConfig.apiLevel.toString()) + command,
            inputFiles = inputFiles,
        )
        val key = "${linkTask.id}:${library.absolutePath}"
        if (cache.isTaskUpToDate(key, fingerprint, listOf(library))) {
            return TaskResult(linkTask.id, true, "Objetos e opções de link sem alterações; biblioteca reutilizada.", "UP-TO-DATE")
        }
        val invalidation = if (cache.hasTaskState(key)) {
            "Fingerprint dos objetos, bibliotecas, opções ou toolchain do linker mudou."
        } else null
        val started = System.nanoTime()
        val result = processRunner.run(command, workingDir)
        val succeeded = result.succeeded && library.isFile
        val log = when {
            !result.succeeded -> result.stderr
            !library.isFile -> "LLD terminou sem produzir a biblioteca esperada: ${library.path}"
            else -> result.stdout
        }
        if (succeeded) cache.markTaskSuccessful(key, fingerprint, listOf(library))
        return TaskResult(
            linkTask.id,
            succeeded,
            log,
            if (succeeded) "RECOMPILED" else "FAILED",
            (System.nanoTime() - started) / 1_000_000,
            invalidation,
        )
    }
}
