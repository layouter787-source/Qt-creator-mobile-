package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File

class JavaTaskExecutor(
    private val config: JavaToolchainConfig,
    private val processRunner: ProcessRunner,
    private val workingDir: File,
) : TaskExecutor {

    private var projectCompiled = false
    private var cachedStatus: String? = null
    private var cachedLog: String = ""
    private var cachedDurationMs: Long = 0L

    @Synchronized
    override fun execute(task: CompileTask): TaskResult {
        if (task.language != Language.JAVA) {
            throw BuildEngineException(
                "JavaTaskExecutor nao sabe compilar '${task.language}' (tarefa '${task.id}')."
            )
        }

        if (config.projectSources.isNotEmpty() && projectCompiled) {
            return TaskResult(task.id, true, "Incluído na compilação incremental Java do módulo.", cachedStatus ?: "RECOMPILED", cachedDurationMs)
        }
        val sources = (config.projectSources.ifEmpty { listOf(task.sourcePath) }).map { resolvePath(it, workingDir) }
        val output = resolveOutputDirectory(config.classOutputDir, task.outputPath, workingDir)
        val normalizedConfig = config.copy(
            classOutputDir = output.absolutePath,
            projectSources = sources.map(File::getAbsolutePath),
            classpathJars = config.classpathJars.filterNot { resolvePath(it, workingDir).canonicalPath == output.canonicalPath },
        )
        val command = JavaCompileCommandBuilder.build(task.copy(sourcePath = sources.firstOrNull()?.absolutePath ?: task.sourcePath), normalizedConfig, sources.map(File::getAbsolutePath))
        val cache = QBuildCompileCache(output.parentFile ?: workingDir)
        val fingerprint = cache.fingerprint(
            signature = listOf("java-task-v2", config.javaPath, config.androidJarPath.orEmpty(), command.joinToString("\u0000")) +
                sources.map { it.absolutePath } + normalizedConfig.classpathJars,
            inputFiles = sources + listOfNotNull(config.androidJarPath?.let { resolvePath(it, workingDir) }) +
                normalizedConfig.classpathJars.map { resolvePath(it, workingDir) } + javaRuntimeInputs(config.javaPath, workingDir),
        )
        val cacheKey = "java:${output.absolutePath}"
        if (cache.isTaskUpToDate(cacheKey, fingerprint, listOf(output))) {
            projectCompiled = true
            cachedStatus = "UP-TO-DATE"
            cachedLog = "Fontes Java, classpath e configuração sem alterações; classes reutilizadas."
            return TaskResult(task.id, true, cachedLog, "UP-TO-DATE")
        }

        val invalidation = if (cache.hasTaskState(cacheKey)) {
            "Fingerprint alterado: fontes Java, classpath, opções ou toolchain."
        } else null
        ClassOutputCleaner.prepare(output, workingDir, sources, dedicated = config.classOutputDir != null)
        val started = System.nanoTime()
        val result = processRunner.run(command, workingDir)
        val duration = (System.nanoTime() - started) / 1_000_000
        val succeeded = result.succeeded
        val log = if (succeeded) result.stdout else result.stderr
        if (succeeded && output.walkTopDown().any { it.isFile }) {
            cache.markTaskSuccessful(cacheKey, fingerprint, listOf(output))
        }
        if (succeeded && config.projectSources.isNotEmpty()) projectCompiled = true
        cachedStatus = if (succeeded) "RECOMPILED" else "FAILED"
        cachedLog = log
        cachedDurationMs = duration
        return TaskResult(task.id, succeeded, log, cachedStatus!!, duration, invalidation)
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
    private var cachedStatus: String? = null
    private var cachedLog: String = ""
    private var cachedDurationMs: Long = 0L

    @Synchronized
    override fun execute(task: CompileTask): TaskResult {
        if (task.language != Language.KOTLIN) {
            throw BuildEngineException(
                "KotlinTaskExecutor nao sabe compilar '${task.language}' (tarefa '${task.id}')."
            )
        }

        if (config.projectSources.isNotEmpty() && projectCompiled) {
            return TaskResult(task.id, true, "Incluído na compilação incremental Kotlin do módulo.", cachedStatus ?: "RECOMPILED", cachedDurationMs)
        }
        val sources = (config.projectSources.ifEmpty { listOf(task.sourcePath) }).map { resolvePath(it, workingDir) }
        val output = resolveOutputDirectory(config.classOutputDir, task.outputPath, workingDir)
        val normalizedConfig = config.copy(
            classOutputDir = output.absolutePath,
            projectSources = sources.map(File::getAbsolutePath),
            classpathJars = config.classpathJars.filterNot { resolvePath(it, workingDir).canonicalPath == output.canonicalPath },
            javaSourceStubs = config.javaSourceStubs.map { resolvePath(it, workingDir) }.map(File::getAbsolutePath),
        )
        val command = KotlinCompileCommandBuilder.build(task.copy(sourcePath = sources.firstOrNull()?.absolutePath ?: task.sourcePath), normalizedConfig, sources.map(File::getAbsolutePath))
        val cache = QBuildCompileCache(output.parentFile ?: workingDir)
        val compilerFiles = listOf(
            File(config.kotlinHome, "lib/kotlin-compiler.jar"),
            File(config.kotlinHome, "lib/kotlin-preloader.jar"),
        ) + listOfNotNull(config.composeCompilerPluginJar?.let(::File))
        val fingerprint = cache.fingerprint(
            signature = listOf(
                "kotlin-task-v2", config.javaPath, config.kotlinHome,
                config.composeCompilerPluginJar.orEmpty(), command.joinToString("\u0000"),
            ) + sources.map { it.absolutePath } + normalizedConfig.classpathJars + normalizedConfig.javaSourceStubs,
            inputFiles = sources + normalizedConfig.javaSourceStubs.map(::File) +
                normalizedConfig.classpathJars.map { resolvePath(it, workingDir) } + compilerFiles + javaRuntimeInputs(config.javaPath, workingDir),
        )
        val cacheKey = "kotlin:${output.absolutePath}"
        if (cache.isTaskUpToDate(cacheKey, fingerprint, listOf(output))) {
            projectCompiled = true
            cachedStatus = "UP-TO-DATE"
            cachedLog = "Fontes Kotlin, classpath e configuração sem alterações; classes reutilizadas."
            return TaskResult(task.id, true, cachedLog, "UP-TO-DATE")
        }

        val invalidation = if (cache.hasTaskState(cacheKey)) {
            "Fingerprint alterado: fontes Kotlin, stubs Java, classpath, opções ou toolchain."
        } else null
        ClassOutputCleaner.prepare(output, workingDir, sources, dedicated = config.classOutputDir != null)
        val started = System.nanoTime()
        val result = processRunner.run(command, workingDir)
        val duration = (System.nanoTime() - started) / 1_000_000
        val succeeded = result.succeeded
        val log = if (succeeded) result.stdout else result.stderr
        if (succeeded && output.walkTopDown().any { it.isFile }) {
            cache.markTaskSuccessful(cacheKey, fingerprint, listOf(output))
        }
        if (succeeded && config.projectSources.isNotEmpty()) projectCompiled = true
        cachedStatus = if (succeeded) "RECOMPILED" else "FAILED"
        cachedLog = log
        cachedDurationMs = duration
        return TaskResult(task.id, succeeded, log, cachedStatus!!, duration, invalidation)
    }
}

/** Relativo = relativo ao projeto. No Android a pasta do processo é `/`, nunca serve de base. */
private fun resolvePath(path: String, workingDir: File): File {
    val file = File(path)
    return (if (file.isAbsolute) file else File(workingDir, path)).canonicalFile
}

private fun javaRuntimeInputs(javaPath: String, workingDir: File): List<File> {
    val javaBinary = resolvePath(javaPath, workingDir)
    if (!javaBinary.isFile) return listOf(javaBinary)
    val javaHome = javaBinary.parentFile?.parentFile ?: return listOf(javaBinary)
    return listOf(
        javaBinary,
        File(javaHome, "lib/modules"),
        File(javaHome, "lib/server/libjvm.so"),
    )
}

private fun resolveOutputDirectory(path: String?, fallbackOutput: String, workingDir: File): File {
    val value = path?.takeIf(String::isNotBlank) ?: File(fallbackOutput).parentFile?.path ?: "."
    return resolvePath(value, workingDir)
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
