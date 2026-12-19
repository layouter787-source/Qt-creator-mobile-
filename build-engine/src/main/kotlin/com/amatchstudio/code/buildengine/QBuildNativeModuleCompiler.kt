package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File

data class QBuildNativeModuleOutput(
    val moduleId: String,
    val sharedLibrary: File,
    val objectFiles: List<File>,
)

data class QBuildNativeCompilationResult(
    val steps: List<PipelineStepResult>,
    val moduleOutputs: Map<String, QBuildNativeModuleOutput>,
) {
    val succeeded: Boolean get() = steps.all { it.succeeded }
}

/** Compila C/C++ de cada módulo e liga os objetos numa biblioteca compartilhada Android. */
class QBuildNativeModuleCompiler(
    private val processRunner: ProcessRunner,
) {
    fun compile(
        moduleOutputs: Map<String, QBuildModuleOutput>,
        ndkConfig: NdkConfig,
        outputRoot: File,
        moduleDependencies: Map<String, List<String>> = emptyMap(),
    ): QBuildNativeCompilationResult {
        val steps = mutableListOf<PipelineStepResult>()
        val outputs = linkedMapOf<String, QBuildNativeModuleOutput>()
        val root = outputRoot.canonicalFile
        root.mkdirs()
        val cache = QBuildCompileCache(root)

        // QBuildJvmModuleCompiler preserves topological dependency order in this map.
        moduleOutputs.values.forEach { moduleOutput ->
            val moduleId = moduleOutput.moduleId
            val sourceFiles = moduleOutput.sources.c.map { it to Language.C } +
                moduleOutput.sources.cpp.map { it to Language.CPP }
            if (sourceFiles.isEmpty()) return@forEach

            val moduleDirectory = File(root, moduleId).canonicalFile
            if (!moduleDirectory.toPath().startsWith(root.toPath())) {
                throw BuildEngineException("Diretório nativo inválido para o módulo '$moduleId'.")
            }
            val objectDirectory = File(moduleDirectory, "obj")
            val libraryDirectory = File(moduleDirectory, "lib/${ndkConfig.abi}")
            objectDirectory.mkdirs()
            libraryDirectory.mkdirs()

            val moduleRoot = moduleOutput.moduleRoot?.canonicalFile
                ?: deriveModuleRoot(sourceFiles.first().first)
            val mainSourceRoot = File(moduleRoot, "src/main")
            val dependencyOutputs = moduleDependencies[moduleId].orEmpty().mapNotNull(moduleOutputs::get)
            val includeDirectories = (
                sourceFiles.map { it.first.parentFile } +
                    listOf(
                        File(mainSourceRoot, "cpp/include"),
                        File(mainSourceRoot, "include"),
                        File(mainSourceRoot, "cpp"),
                        File(mainSourceRoot, "c"),
                        File(moduleRoot, "src/native/include"),
                        File(moduleRoot, "src/native"),
                    ) +
                    dependencyOutputs.flatMap { dependency ->
                        val dependencyRoot = dependency.moduleRoot?.canonicalFile ?: return@flatMap emptyList()
                        listOf(
                            File(dependencyRoot, "src/main/cpp/include"),
                            File(dependencyRoot, "src/main/include"),
                            File(dependencyRoot, "src/main/cpp"),
                            File(dependencyRoot, "src/main/c"),
                            File(dependencyRoot, "src/native/include"),
                            File(dependencyRoot, "src/native"),
                        )
                    }
                ).filter { it.isDirectory }.distinctBy { it.canonicalPath }

            val compileTasks = mutableListOf<CompileTask>()
            val objectFiles = mutableListOf<File>()
            sourceFiles.sortedBy { it.first.absolutePath }.forEach { (source, language) ->
                val relative = source.relativeTo(moduleRoot).invariantSeparatorsPath
                val stem = source.nameWithoutExtension + "-" + relative.hashCode().toUInt().toString(16)
                val objectFile = File(objectDirectory, stem + ".o")
                val task = CompileTask(
                    id = "qbuild-native:$moduleId:${source.name}",
                    language = language,
                    sourcePath = source.absolutePath,
                    outputPath = objectFile.absolutePath,
                )
                val dependencyFile = File(objectDirectory, stem + ".d")
                val command = CppCompileCommandBuilder.build(task, ndkConfig, dependencyFile.absolutePath).toMutableList()
                val compileIndex = command.indexOf("-c").let { if (it < 0) command.size else it }
                val includeArgs = includeDirectories.flatMap { listOf("-I", it.absolutePath) }
                command.addAll(compileIndex, includeArgs)

                val includeCandidates = cppIncludeCandidates(
                    source,
                    includeDirectories + File(ndkConfig.sysrootPath, "usr/include"),
                )
                fun fingerprint(dependencies: List<File>): String = cache.fingerprint(
                    signature = listOf("qbuild-native-v3", ndkConfig.abi, ndkConfig.apiLevel.toString()) + command,
                    inputFiles = (listOf(source, File(ndkConfig.clangPath)) + dependencies + includeCandidates).distinctBy {
                        it.absoluteFile.normalize().path
                    },
                )
                val oldDependencies = readCppDependencies(dependencyFile)
                val inputFingerprint = fingerprint(oldDependencies)
                val taskKey = "$moduleId:${source.relativeTo(moduleRoot).invariantSeparatorsPath}"
                if (cache.isTaskUpToDate(taskKey, inputFingerprint, listOf(objectFile, dependencyFile))) {
                    steps += PipelineStepResult(
                        "qbuild-native-compile:$moduleId:${source.name}", true,
                        "Fonte e dependências C/C++ sem alterações; objeto reutilizado.",
                        status = "UP-TO-DATE",
                    )
                } else {
                    if (cache.hasTaskState(taskKey)) {
                        steps += PipelineStepResult(
                            "qbuild-native-invalidated:$moduleId:${source.name}", true,
                            "Fingerprint alterado em ${source.relativeTo(moduleRoot).invariantSeparatorsPath} ou num header incluído; objeto invalidado.",
                            status = "INVALIDATED",
                        )
                    }
                    val started = System.nanoTime()
                    val result = processRunner.run(command, source.parentFile)
                    val log = if (result.succeeded) result.stdout else result.stderr
                    if (!result.succeeded || !objectFile.isFile) {
                        steps += PipelineStepResult(
                            "qbuild-native-compile:$moduleId:${source.name}", false,
                            if (result.succeeded) "Clang terminou sem produzir o objeto esperado: ${objectFile.path}" else log,
                            status = "FAILED",
                            durationMs = (System.nanoTime() - started) / 1_000_000,
                        )
                        return QBuildNativeCompilationResult(steps, outputs)
                    }
                    steps += PipelineStepResult(
                        "qbuild-native-compile:$moduleId:${source.name}", true, log,
                        status = "RECOMPILED",
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                    )
                    val currentDependencies = readCppDependencies(dependencyFile)
                    if (dependencyFile.isFile) {
                        cache.markTaskSuccessful(taskKey, fingerprint(currentDependencies), listOf(objectFile, dependencyFile))
                    }
                }

                compileTasks += task
                objectFiles += objectFile
            }

            val library = File(libraryDirectory, "lib$moduleId.so")
            val linkTask = LinkTask(
                id = "qbuild-native-link:$moduleId",
                targetId = moduleId,
                inputTaskIds = compileTasks.map { it.id }.toSet(),
                outputPath = library.absolutePath,
            )
            val dependencyLibraries = dependencyOutputs.mapNotNull { outputs[it.moduleId]?.sharedLibrary }
            val linkCommand = CppLinkCommandBuilder.build(
                linkTask,
                objectFiles.map { it.absolutePath },
                ndkConfig,
                dependencyLibraries.map { it.absolutePath },
            )
            val linkerRuntime = File(ndkConfig.clangPath).parentFile?.parentFile?.resolve("lib")
            val linkerInputs = objectFiles + dependencyLibraries + listOfNotNull(
                File(ndkConfig.clangPath),
                File(ndkConfig.sysrootPath, "usr/lib/${ndkConfig.abi}"),
                linkerRuntime,
            )
            val linkFingerprint = cache.fingerprint(
                signature = listOf("qbuild-native-link-v2", ndkConfig.abi, ndkConfig.apiLevel.toString()) + linkCommand,
                inputFiles = linkerInputs,
            )
            val linkTaskKey = "$moduleId:link:${ndkConfig.abi}"
            if (cache.isTaskUpToDate(linkTaskKey, linkFingerprint, listOf(library))) {
                steps += PipelineStepResult(
                    "qbuild-native-link:$moduleId", true,
                    "Objetos, dependências e opções de link sem alterações; biblioteca reutilizada.",
                    status = "UP-TO-DATE",
                )
            } else {
                if (cache.hasTaskState(linkTaskKey)) {
                    steps += PipelineStepResult(
                        "qbuild-native-invalidated-link:$moduleId", true,
                        "Objetos, dependência nativa ou configuração do linker mudaram; biblioteca invalidada.",
                        status = "INVALIDATED",
                    )
                }
                val started = System.nanoTime()
                val linkResult = processRunner.run(linkCommand, moduleDirectory)
                if (!linkResult.succeeded || !library.isFile) {
                    steps += PipelineStepResult(
                        "qbuild-native-link:$moduleId", false,
                        if (linkResult.succeeded) "LLD terminou sem produzir a biblioteca esperada: ${library.path}" else linkResult.stderr,
                        status = "FAILED",
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                    )
                    return QBuildNativeCompilationResult(steps, outputs)
                }
                steps += PipelineStepResult(
                    "qbuild-native-link:$moduleId", true, linkResult.stdout,
                    status = "RECOMPILED",
                    durationMs = (System.nanoTime() - started) / 1_000_000,
                )
                cache.markTaskSuccessful(linkTaskKey, linkFingerprint, listOf(library))
            }

            outputs[moduleId] = QBuildNativeModuleOutput(moduleId, library, objectFiles)
        }

        return QBuildNativeCompilationResult(steps, outputs)
    }

    private fun deriveModuleRoot(source: File): File {
        var cursor: File? = source.canonicalFile
        while (cursor != null) {
            if (File(cursor, "src/main").isDirectory || File(cursor, "src/native").isDirectory ||
                File(cursor, "src/cpp").isDirectory
            ) return cursor
            cursor = cursor.parentFile
        }
        throw BuildEngineException("Não foi possível determinar a raiz do módulo nativo: ${source.path}")
    }
}
