package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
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
    ): QBuildNativeCompilationResult {
        val steps = mutableListOf<PipelineStepResult>()
        val outputs = linkedMapOf<String, QBuildNativeModuleOutput>()
        val root = outputRoot.canonicalFile
        root.mkdirs()

        moduleOutputs.toSortedMap().forEach { (moduleId, moduleOutput) ->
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

            val includeDirectories = listOf(
                File(moduleOutput.sources.cpp.firstOrNull()?.parentFile ?: moduleOutput.sources.c.first().parentFile, "include"),
                File(moduleOutput.sources.cpp.firstOrNull()?.parentFile ?: moduleOutput.sources.c.first().parentFile, "..").canonicalFile,
                File(moduleOutput.sources.cpp.firstOrNull()?.parentFile ?: moduleOutput.sources.c.first().parentFile, "../include").canonicalFile,
            ).filter { it.isDirectory }.distinctBy { it.canonicalPath }

            val compileTasks = mutableListOf<CompileTask>()
            val objectFiles = mutableListOf<File>()
            sourceFiles.sortedBy { it.first.absolutePath }.forEach { (source, language) ->
                val relative = source.relativeTo(File(source.path.substringBefore("/src/main/"))).invariantSeparatorsPath
                val stem = source.nameWithoutExtension + "-" + relative.hashCode().toUInt().toString(16)
                val objectFile = File(objectDirectory, stem + ".o")
                val task = CompileTask(
                    id = "qbuild-native:$moduleId:${source.name}",
                    language = language,
                    sourcePath = source.absolutePath,
                    outputPath = objectFile.absolutePath,
                )
                val command = CppCompileCommandBuilder.build(task, ndkConfig).toMutableList()
                val compileIndex = command.indexOf("-c").let { if (it < 0) command.size else it }
                val includeArgs = includeDirectories.flatMap { listOf("-I", it.absolutePath) }
                command.addAll(compileIndex, includeArgs)

                val result = processRunner.run(command, source.parentFile)
                steps += PipelineStepResult(
                    "qbuild-native-compile:$moduleId:${source.name}",
                    result.succeeded,
                    if (result.succeeded) result.stdout else result.stderr,
                )
                if (!result.succeeded) return QBuildNativeCompilationResult(steps, outputs)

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
            val linkCommand = CppLinkCommandBuilder.build(linkTask, objectFiles.map { it.absolutePath }, ndkConfig)
            val linkResult = processRunner.run(linkCommand, moduleDirectory)
            steps += PipelineStepResult(
                "qbuild-native-link:$moduleId",
                linkResult.succeeded,
                if (linkResult.succeeded) linkResult.stdout else linkResult.stderr,
            )
            if (!linkResult.succeeded) return QBuildNativeCompilationResult(steps, outputs)

            outputs[moduleId] = QBuildNativeModuleOutput(moduleId, library, objectFiles)
        }

        return QBuildNativeCompilationResult(steps, outputs)
    }
}
