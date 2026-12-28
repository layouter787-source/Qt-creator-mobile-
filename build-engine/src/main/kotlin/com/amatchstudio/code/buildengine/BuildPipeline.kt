package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Target
import java.io.File
import java.io.IOException

/** Resultado de uma etapa individual do pipeline, para diagnostico claro de onde algo falhou. */
data class PipelineStepResult(
    val stepName: String,
    val succeeded: Boolean,
    val log: String,
    val status: String = if (succeeded) "RECOMPILED" else "FAILED",
    val durationMs: Long = 0L,
)

data class BuildPipelineResult(
    val steps: List<PipelineStepResult>,
    val outputApkPath: String?,
) {
    val succeeded: Boolean get() = steps.all { it.succeeded }
}

/**
 * Orquestra o pipeline completo: codigo-fonte -> compilar -> linkar (C/C++) ->
 * dex (Java/Kotlin) -> empacotar (aapt2) -> assinar (apksigner). Para na
 * primeira etapa que falhar - nunca continua "fingindo sucesso".
 */
class BuildPipeline(
    private val taskExecutor: TaskExecutor,
    private val linkExecutor: LinkExecutor,
    private val dexer: Dexer,
    private val aapt2Linker: Aapt2Linker,
    private val apkSigner: ApkSigner,
    private val nativeRuntimeLibraries: Map<String, String> = emptyMap(),
    private val jvmClassOutputDirectories: List<File> = emptyList(),
    /** Optional native topological planner supplied by the Android/JNI adapter. */
    private val taskOrderResolver: ((List<String>, List<Pair<String, String>>) -> List<String>)? = null,
) {

    /** @param buildDir pasta dos artefatos intermediarios (ver [BuildPlanner.plan]). */
    fun build(
        target: Target,
        manifestPath: String,
        outputApkPath: String,
        buildDir: String = "build",
    ): BuildPipelineResult {
        val steps = mutableListOf<PipelineStepResult>()
        val graph = BuildPlanner.plan(target, buildDir)
        val taskDependencies = buildList {
            graph.compileTasks.forEach { task ->
                task.dependsOn.forEach { dependency -> add(task.id to dependency) }
            }
            graph.linkTasks.forEach { task ->
                task.inputTaskIds.forEach { dependency -> add(task.id to dependency) }
            }
        }
        val taskIds = graph.compileTasks.map { it.id } + graph.linkTasks.map { it.id }
        val executionOrder = taskOrderResolver?.invoke(taskIds, taskDependencies)
            ?: graph.executionOrder()
        if (executionOrder.size != taskIds.size || executionOrder.toSet() != taskIds.toSet()) {
            throw BuildEngineException("O planeador de build devolveu uma ordem de tarefas incompleta ou inválida.")
        }
        val orderIndex = executionOrder.withIndex().associate { it.value to it.index }
        val orderedCompileTasks = graph.compileTasks.sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE }
        graph.linkTasks.forEach { link ->
            val linkPosition = orderIndex[link.id] ?: throw BuildEngineException("Tarefa de link ausente no plano.")
            if (link.inputTaskIds.any { (orderIndex[it] ?: Int.MAX_VALUE) >= linkPosition }) {
                throw BuildEngineException("O plano coloca o link antes de uma das suas tarefas de compilação.")
            }
        }

        // Os compiladores JVM escrevem classes no diretório -d, respeitando o package
        // declarado no fonte. O caminho nominal *.class do BuildPlanner é apenas um
        // destino lógico e não corresponde necessariamente ao ficheiro produzido.
        val classOutputDirectories = (jvmClassOutputDirectories.ifEmpty {
            orderedCompileTasks
                .filter { it.language.name == "JAVA" || it.language.name == "KOTLIN" }
                .mapNotNull { File(it.outputPath).parentFile }
        }).distinctBy { it.absoluteFile.normalize().path }
        classOutputDirectories.forEach { it.mkdirs() }

        // 1) Compilar cada arquivo fonte com o executor da linguagem correspondente.
        for (compileTask in orderedCompileTasks) {
            val result = taskExecutor.execute(compileTask)
            result.invalidation?.let { reason ->
                steps += PipelineStepResult("invalidate:${compileTask.sourcePath}", true, reason, "INVALIDATED")
            }
            steps += PipelineStepResult(
                "compile:${compileTask.sourcePath}", result.succeeded, result.log,
                result.status, result.durationMs,
            )
            if (!result.succeeded) return BuildPipelineResult(steps, null)
        }

        // 2) Linkar os .o (C/C++) em .so, se houver algum nesta target.
        val hasNativeSources = target.sources.c.isNotEmpty() || target.sources.cpp.isNotEmpty()
        var linkedSoPath: String? = null
        if (hasNativeSources) {
            val linkTask = graph.linkTasks.first()
            val result = linkExecutor.execute(linkTask, graph)
            result.invalidation?.let { reason ->
                steps += PipelineStepResult("invalidate:link:${target.id}", true, reason, "INVALIDATED")
            }
            steps += PipelineStepResult("link:${target.id}", result.succeeded, result.log, result.status, result.durationMs)
            if (!result.succeeded) return BuildPipelineResult(steps, null)
            linkedSoPath = linkTask.outputPath
        }

        // 3) Converter os .class reais (Java/Kotlin) em classes.dex.
        // Kotlin pode gerar *Kt.class, classes internas e vários ficheiros por fonte;
        // Java/Kotlin também respeitam o package e criam subpastas. Nunca passar ao D8
        // os caminhos nominais calculados por BuildPlanner, que podem nem existir.
        val hasJvmSources = graph.compileTasks.any {
            it.language.name == "JAVA" || it.language.name == "KOTLIN"
        }
        val classFiles = classOutputDirectories
            .flatMap { directory -> directory.walkTopDown().filter { it.isFile && it.extension == "class" }.toList() }
            .distinctBy { it.canonicalPath }
            .sortedBy { it.absolutePath }
        var dexPath: String? = null
        if (hasJvmSources) {
            if (classFiles.isEmpty()) {
                steps += PipelineStepResult(
                    "dex:${target.id}",
                    false,
                    "A compilação Java/Kotlin terminou sem produzir ficheiros .class. Verifica o log do compilador e o diretório de saída.",
                )
                return BuildPipelineResult(steps, null)
            }
            val dexOutputDir = File(outputApkPath).parentFile?.resolve("dex")?.path ?: "dex"
            val result = dexer.dex(classFiles.map { it.absolutePath }, dexOutputDir)
            steps += PipelineStepResult("dex:${target.id}", result.succeeded, result.log, result.status, result.durationMs)
            if (!result.succeeded) return BuildPipelineResult(steps, null)
            dexPath = File(dexOutputDir, "classes.dex").path
        }

        // 4) Gerar o APK base (recursos + manifesto) via aapt2 link.
        val linkResult = aapt2Linker.link(manifestPath, outputApkPath)
        steps += PipelineStepResult("aapt2-link:${target.id}", linkResult.succeeded, linkResult.log, linkResult.status, linkResult.durationMs)
        if (!linkResult.succeeded) return BuildPipelineResult(steps, null)

        // 5) Injetar .so/.dex compilados dentro do APK base. Qualquer erro de arquivo (um .so
        //    que o linker disse ter gerado mas nao existe, disco cheio, etc.) vira uma etapa
        //    que FALHOU, em vez de derrubar o pipeline com uma excecao.
        val extraEntries = buildMap {
            linkedSoPath?.let { put("lib/${DeviceAbi.current.abi}/lib${target.id}.so", it) }
            nativeRuntimeLibraries.forEach { (apkPath, filePath) -> if (File(filePath).isFile) put(apkPath, filePath) }
            dexPath?.let { put("classes.dex", it) }
        }
        if (extraEntries.isNotEmpty()) {
            try {
                ApkAssembler.addEntries(outputApkPath, extraEntries)
                steps += PipelineStepResult("assemble:${target.id}", true, "Entradas adicionadas: ${extraEntries.keys}")
            } catch (e: BuildEngineException) {
                steps += PipelineStepResult("assemble:${target.id}", false, e.message ?: "Falha ao montar o APK.")
                return BuildPipelineResult(steps, null)
            } catch (e: IOException) {
                steps += PipelineStepResult("assemble:${target.id}", false, "Erro de arquivo ao montar o APK: ${e.message}")
                return BuildPipelineResult(steps, null)
            }
        }

        // 6) Assinar o APK final - sem isso o Android recusa a instalacao.
        val signResult = apkSigner.sign(outputApkPath)
        steps += PipelineStepResult("sign:${target.id}", signResult.succeeded, signResult.log, signResult.status, signResult.durationMs)
        if (!signResult.succeeded) return BuildPipelineResult(steps, null)

        return BuildPipelineResult(steps, outputApkPath)
    }
}
