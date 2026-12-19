package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.Language
import java.io.File

data class QBuildJvmToolchain(
    val javaPath: String,
    val androidJarPath: String? = null,
    val kotlinHome: String? = null,
    val composeCompilerPluginJar: String? = null,
    val kotlinRuntimeClasspath: List<File> = emptyList(),
)

data class QBuildModuleOutput(
    val moduleId: String,
    val classesDirectory: File,
    val sources: QBuildModuleSources,
    val moduleRoot: File? = null,
    val kotlinClassesDirectory: File = File(classesDirectory, "kotlin"),
    val javaClassesDirectory: File = File(classesDirectory, "java"),
)

data class QBuildCompilationResult(
    val steps: List<PipelineStepResult>,
    val moduleOutputs: Map<String, QBuildModuleOutput>,
) {
    val succeeded: Boolean get() = steps.all { it.succeeded }
}

/**
 * Compila fontes Java/Kotlin dos módulos na ordem do ModuleBuildPlan.
 * Kotlin é compilado primeiro com stubs Java; javac executa depois contra
 * as classes Kotlin produzidas, permitindo referências cruzadas.
 *
 * Fontes C/C++ e recursos são devolvidos no resultado para as próximas fases;
 * este componente não afirma que já os linka ou empacota.
 */
class QBuildJvmModuleCompiler(
    private val processRunner: ProcessRunner,
) {
    fun compile(
        workspaceRoot: File,
        plan: ModuleBuildPlan,
        dependencies: List<QBuildResolvedModuleDependencies>,
        toolchain: QBuildJvmToolchain,
        outputRoot: File,
        generatedJavaSources: Map<String, List<File>> = emptyMap(),
    ): QBuildCompilationResult {
        val dependencyByModule = dependencies.associateBy { it.moduleId }
        val moduleById = plan.orderedModules.associateBy { it.id }
        val outputs = linkedMapOf<String, QBuildModuleOutput>()
        val steps = mutableListOf<PipelineStepResult>()
        val root = workspaceRoot.canonicalFile

        plan.orderedModules.forEach { module ->
            val scannedSources = QBuildModuleSourceScanner.scan(root, module)
            val generatedJava = generatedJavaSources[module.id].orEmpty().map { generated ->
                val canonical = generated.canonicalFile
                if (!canonical.toPath().startsWith(outputRoot.canonicalFile.toPath())) {
                    throw BuildEngineException("Fonte Java gerada fora da pasta QBuild: ${generated.path}")
                }
                if (!canonical.isFile) throw BuildEngineException("Fonte Java gerada não encontrada: ${canonical.path}")
                canonical
            }
            val sources = scannedSources.copy(java = (scannedSources.java + generatedJava).distinctBy { it.canonicalPath })
            val moduleRoot = File(root, module.path).canonicalFile
            val classesDirectory = File(outputRoot, module.id + "/classes").canonicalFile
            val kotlinClassesDirectory = File(classesDirectory, "kotlin")
            val javaClassesDirectory = File(classesDirectory, "java")
            val canonicalOutputRoot = outputRoot.canonicalFile
            if (!classesDirectory.toPath().startsWith(canonicalOutputRoot.toPath())) {
                throw BuildEngineException("Pasta de saída inválida para o módulo '${module.id}'.")
            }
            val moduleDependencies = dependencyByModule[module.id]
                ?: QBuildResolvedModuleDependencies(module.id, emptyList(), emptyList(), emptyList(), emptyList())
            val projectClasspath = collectProjectClasspath(module, moduleById, outputs, outputRoot)
            val externalClasspath = moduleDependencies.compileClasspath.map { it.absolutePath }
            val kotlinRuntimeClasspath = toolchain.kotlinRuntimeClasspath.map { it.absolutePath }
            val compileClasspath = (externalClasspath + projectClasspath.map { it.absolutePath } + kotlinRuntimeClasspath).distinct()

            val cache = QBuildCompileCache(outputRoot)
            val toolchainFiles = buildList {
                add(File(toolchain.javaPath))
                File(toolchain.javaPath).takeIf { it.isFile }?.parentFile?.parentFile?.let { javaHome ->
                    add(File(javaHome, "lib/modules"))
                    add(File(javaHome, "lib/server/libjvm.so"))
                }
                toolchain.androidJarPath?.let { add(File(it)) }
                toolchain.kotlinHome?.let { home ->
                    add(File(home, "lib/kotlin-compiler.jar"))
                    add(File(home, "lib/kotlin-preloader.jar"))
                }
                toolchain.composeCompilerPluginJar?.let { add(File(it)) }
            }
            classesDirectory.mkdirs()
            // Remove classes left by the old flat output layout once; language outputs now persist independently.
            classesDirectory.listFiles().orEmpty().filter { it.isFile && it.extension == "class" }.forEach(File::delete)
            val moduleSignature = listOf(
                module.id,
                module.type.name,
                module.namespace.orEmpty(),
                module.minSdk?.toString().orEmpty(),
                toolchain.javaPath,
                toolchain.kotlinHome.orEmpty(),
                toolchain.composeCompilerPluginJar.orEmpty(),
                toolchain.kotlinRuntimeClasspath.joinToString(File.pathSeparator),
                compileClasspath.joinToString(File.pathSeparator),
            )

            if (sources.kotlin.isNotEmpty()) {
                val kotlinHome = toolchain.kotlinHome
                    ?: throw BuildEngineException("O módulo '${module.id}' contém Kotlin, mas o Kotlin não está instalado.")
                val kotlinCompiler = File(kotlinHome, "lib/kotlin-compiler.jar")
                val kotlinPreloader = File(kotlinHome, "lib/kotlin-preloader.jar")
                if (!kotlinCompiler.isFile || !kotlinPreloader.isFile) {
                    throw BuildEngineException("O toolchain Kotlin está incompleto para o módulo '${module.id}'.")
                }

                val kotlinFingerprint = cache.fingerprint(
                    signature = listOf("qbuild-kotlin-v2") + moduleSignature,
                    inputFiles = sources.kotlin + sources.java + generatedJava + compileClasspath.map(::File) + toolchainFiles,
                )
                val kotlinTaskKey = "${module.id}:kotlin"
                if (cache.isTaskUpToDate(kotlinTaskKey, kotlinFingerprint, listOf(kotlinClassesDirectory))) {
                    steps += PipelineStepResult(
                        "qbuild-cache-hit:${module.id}:kotlin", true,
                        "Kotlin: ${sources.kotlin.size} ficheiro(s), classpath e toolchain atualizados; classes reutilizadas.",
                        status = "UP-TO-DATE",
                    )
                } else {
                    if (cache.hasTaskState(kotlinTaskKey)) {
                        steps += PipelineStepResult(
                            "qbuild-invalidated:${module.id}:kotlin", true,
                            "Fontes Kotlin, stubs Java, classpath, opções ou toolchain mudaram; tarefa invalidada.",
                            status = "INVALIDATED",
                        )
                    }
                    kotlinClassesDirectory.deleteRecursively()
                    kotlinClassesDirectory.mkdirs()

                    val usesCompose = sources.kotlin.any { it.readText().contains("androidx.compose") }
                    val config = KotlinToolchainConfig(
                        javaPath = toolchain.javaPath,
                        kotlinHome = kotlinHome,
                        classpathJars = listOfNotNull(toolchain.androidJarPath) + compileClasspath +
                            listOf(javaClassesDirectory.absolutePath, kotlinClassesDirectory.absolutePath),
                        composeCompilerPluginJar = if (usesCompose) toolchain.composeCompilerPluginJar else null,
                        classOutputDir = kotlinClassesDirectory.absolutePath,
                        javaSourceStubs = sources.java.map { it.absolutePath },
                    )
                    val task = CompileTask(
                        id = "qbuild:${module.id}:kotlin",
                        language = Language.KOTLIN,
                        sourcePath = sources.kotlin.first().absolutePath,
                        outputPath = File(kotlinClassesDirectory, "qbuild-kotlin.class").absolutePath,
                    )
                    val started = System.nanoTime()
                    val command = KotlinCompileCommandBuilder.build(task, config, sources.kotlin.map { it.absolutePath })
                    val result = processRunner.run(command, root)
                    steps += PipelineStepResult(
                        "qbuild-kotlin:${module.id}", result.succeeded,
                        buildString {
                            append("Ficheiros Kotlin recompilados: ")
                            append(sources.kotlin.joinToString { it.relativeTo(root).invariantSeparatorsPath })
                            val diagnostics = if (result.succeeded) result.stdout else result.stderr
                            if (diagnostics.isNotBlank()) append("\n").append(diagnostics)
                        },
                        status = if (result.succeeded) "RECOMPILED" else "FAILED",
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                    )
                    if (!result.succeeded) return QBuildCompilationResult(steps, outputs)
                    cache.markTaskSuccessful("${module.id}:kotlin", kotlinFingerprint, listOf(kotlinClassesDirectory))
                }
            } else {
                kotlinClassesDirectory.deleteRecursively()
                cache.invalidateTask("${module.id}:kotlin")
            }

            if (sources.java.isNotEmpty()) {
                val javaFingerprint = cache.fingerprint(
                    signature = listOf("qbuild-java-v2") + moduleSignature,
                    inputFiles = sources.java + generatedJava + compileClasspath.map(::File) +
                        listOf(kotlinClassesDirectory, File(toolchain.javaPath)),
                )
                val javaTaskKey = "${module.id}:java"
                if (cache.isTaskUpToDate(javaTaskKey, javaFingerprint, listOf(javaClassesDirectory))) {
                    steps += PipelineStepResult(
                        "qbuild-cache-hit:${module.id}:java", true,
                        "Java: ${sources.java.size} ficheiro(s), classpath e toolchain atualizados; classes reutilizadas.",
                        status = "UP-TO-DATE",
                    )
                } else {
                    if (cache.hasTaskState(javaTaskKey)) {
                        steps += PipelineStepResult(
                            "qbuild-invalidated:${module.id}:java", true,
                            "Fontes Java, classpath, opções ou toolchain mudaram; tarefa invalidada.",
                            status = "INVALIDATED",
                        )
                    }
                    javaClassesDirectory.deleteRecursively()
                    javaClassesDirectory.mkdirs()
                    val config = JavaToolchainConfig(
                        javaPath = toolchain.javaPath,
                        androidJarPath = toolchain.androidJarPath,
                        classOutputDir = javaClassesDirectory.absolutePath,
                        classpathJars = compileClasspath + kotlinClassesDirectory.absolutePath + javaClassesDirectory.absolutePath,
                    )
                    val task = CompileTask(
                        id = "qbuild:${module.id}:java",
                        language = Language.JAVA,
                        sourcePath = sources.java.first().absolutePath,
                        outputPath = File(javaClassesDirectory, "qbuild-java.class").absolutePath,
                    )
                    val started = System.nanoTime()
                    val command = JavaCompileCommandBuilder.build(task, config, sources.java.map { it.absolutePath })
                    val result = processRunner.run(command, root)
                    steps += PipelineStepResult(
                        "qbuild-java:${module.id}", result.succeeded,
                        buildString {
                            append("Ficheiros Java recompilados: ")
                            append(sources.java.joinToString { it.relativeTo(root).invariantSeparatorsPath })
                            val diagnostics = if (result.succeeded) result.stdout else result.stderr
                            if (diagnostics.isNotBlank()) append("\n").append(diagnostics)
                        },
                        status = if (result.succeeded) "RECOMPILED" else "FAILED",
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                    )
                    if (!result.succeeded) return QBuildCompilationResult(steps, outputs)
                    cache.markTaskSuccessful("${module.id}:java", javaFingerprint, listOf(javaClassesDirectory))
                }
            } else {
                javaClassesDirectory.deleteRecursively()
                cache.invalidateTask("${module.id}:java")
            }

            outputs[module.id] = QBuildModuleOutput(
                module.id, classesDirectory, sources, moduleRoot, kotlinClassesDirectory, javaClassesDirectory,
            )
        }

        return QBuildCompilationResult(steps, outputs)
    }

    private fun collectProjectClasspath(
        module: BuildModule,
        modulesById: Map<String, BuildModule>,
        outputs: Map<String, QBuildModuleOutput>,
        outputRoot: File,
    ): List<File> {
        val visited = linkedSetOf<String>()
        val classpath = mutableListOf<File>()

        fun visit(current: BuildModule) {
            current.dependencies
                .filter { dependency ->
                    dependency.kind == BuildDependencyKind.PROJECT &&
                        if (current.id == module.id) {
                            dependency.scope != com.amatchstudio.code.projectmodel.BuildDependencyScope.RUNTIME_ONLY
                        } else {
                            dependency.scope == com.amatchstudio.code.projectmodel.BuildDependencyScope.API
                        }
                }
                .map { modulesById[it.notation] ?: throw BuildEngineException("Dependência de módulo ausente: ${it.notation}") }
                .sortedBy { it.id }
                .forEach { dependency ->
                    if (visited.add(dependency.id)) {
                        val output = outputs[dependency.id]
                        classpath += if (output != null) {
                            output.classDirectories
                        } else {
                            listOf(
                                File(outputRoot, dependency.id + "/classes/kotlin"),
                                File(outputRoot, dependency.id + "/classes/java"),
                            ).filter { it.isDirectory }
                        }
                        visit(dependency)
                    }
                }
        }

        visit(module)
        return classpath.filter { it.isDirectory }.distinctBy { it.canonicalPath }
    }
}

private val QBuildModuleOutput.classDirectories: List<File>
    get() = listOf(kotlinClassesDirectory, javaClassesDirectory).filter { it.isDirectory }
