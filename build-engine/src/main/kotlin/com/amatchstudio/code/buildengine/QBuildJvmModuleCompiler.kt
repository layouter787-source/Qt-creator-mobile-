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
            // Artefactos do antigo layout plano não pertencem às saídas atuais por linguagem.
            val legacyFlatClasses = classesDirectory.listFiles().orEmpty().filter { it.isFile && it.extension == "class" }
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

            val moduleSignature = listOf(
                "qbuild-jvm-config-v3",
                module.id,
                module.type.name,
                module.namespace.orEmpty(),
                module.minSdk?.toString().orEmpty(),
                "java-release-17",
                "kotlin-jvm-target-17",
                toolchain.javaPath,
                toolchain.kotlinHome.orEmpty(),
                toolchain.composeCompilerPluginJar.orEmpty(),
                toolchain.kotlinRuntimeClasspath.joinToString(File.pathSeparator),
                compileClasspath.joinToString(File.pathSeparator),
            )

            val configurationFingerprint = cache.fingerprint(
                signature = moduleSignature + gradleConfigurationFiles(root, moduleRoot).map { it.canonicalPath },
                inputFiles = compileClasspath.map(::File) + toolchainFiles + gradleConfigurationFiles(root, moduleRoot),
            )
            val allSources = (sources.kotlin + sources.java).distinctBy(File::getCanonicalPath)
            val sourceFingerprints = JvmSourceDependencyGraph.fingerprints(allSources)
            val dependencyGraph = JvmSourceDependencyGraph.index(allSources)
            val store = JvmIncrementalStateStore(outputRoot, module.id)
            val previous = store.read()
            val kotlinTaskKey = "${module.id}:kotlin"
            val javaTaskKey = "${module.id}:java"
            val kotlinFingerprint = cache.fingerprint(
                signature = listOf("qbuild-kotlin-files-v3", configurationFingerprint),
                inputFiles = sources.kotlin,
            )
            val javaFingerprint = cache.fingerprint(
                signature = listOf("qbuild-java-files-v3", configurationFingerprint),
                inputFiles = sources.java,
            )
            val previousHadKotlin = previous?.sourceFingerprints?.keys?.any { it.endsWith(".kt") } == true
            val previousHadJava = previous?.sourceFingerprints?.keys?.any { it.endsWith(".java") } == true
            val corruptOutput = previous != null && (
                ((sources.kotlin.isNotEmpty() || previousHadKotlin) &&
                    !cache.areTaskOutputsIntact(kotlinTaskKey, listOf(kotlinClassesDirectory))) ||
                    ((sources.java.isNotEmpty() || previousHadJava) &&
                        !cache.areTaskOutputsIntact(javaTaskKey, listOf(javaClassesDirectory)))
                )
            val fullRebuild = previous == null ||
                previous.configurationFingerprint != configurationFingerprint || corruptOutput
            val changed = sourceFingerprints.keys.filterTo(linkedSetOf()) { previous?.sourceFingerprints?.get(it) != sourceFingerprints[it] }
            val removed = previous?.sourceFingerprints?.keys.orEmpty() - sourceFingerprints.keys
            val dirty = if (fullRebuild) sourceFingerprints.keys else affectedSources(changed + removed, previous?.dependencies.orEmpty())
                .intersect(sourceFingerprints.keys)
            val invalidationReason = when {
                previous == null -> null
                previous.configurationFingerprint != configurationFingerprint -> "Classpath, opções, SDK ou toolchain alterados; módulo invalidado."
                corruptOutput -> "Artefactos de saída ausentes ou alterados; módulo invalidado por integridade."
                else -> null
            }
            if (invalidationReason != null) {
                steps += PipelineStepResult("qbuild-invalidated:${module.id}", true, invalidationReason, "INVALIDATED")
            }
            val invalidatedDependents = dirty - changed
            if (!fullRebuild && invalidatedDependents.isNotEmpty()) {
                steps += PipelineStepResult(
                    "qbuild-source-dependencies:${module.id}", true,
                    "Dependências invalidadas por alterações nas fontes: " + invalidatedDependents
                        .sorted().joinToString { File(it).relativeTo(root).invariantSeparatorsPath },
                    "INVALIDATED",
                )
            }

            val transaction = JvmOutputTransaction(outputRoot)
            val stagingRoot = File(outputRoot, ".qbuild-tmp/${sha256(module.id).take(16)}-${System.nanoTime()}")
                .canonicalFile
            if (!stagingRoot.toPath().startsWith(outputRoot.canonicalFile.toPath())) {
                throw BuildEngineException("Pasta temporária inválida para o módulo '${module.id}'.")
            }
            val kotlinStage = File(stagingRoot, "kotlin")
            val javaStage = File(stagingRoot, "java")
            val kotlinDirty = sources.kotlin.filter { it.canonicalPath in dirty }
            val javaDirty = sources.java.filter { it.canonicalPath in dirty }
            var outputsCommitted = false
            var kotlinGroupName: String? = null
            try {
                transaction.backup(legacyFlatClasses)
                if (fullRebuild) {
                    transaction.replaceDirectory(kotlinClassesDirectory)
                    transaction.replaceDirectory(javaClassesDirectory)
                } else {
                    val moduleClasses = classesDirectory.canonicalFile.toPath()
                    val oldOutputFiles = (dirty + removed).flatMap { source ->
                        previous?.outputsBySource?.get(source).orEmpty().map(::File).filter { output ->
                            output.canonicalFile.toPath().startsWith(moduleClasses) && output.extension == "class"
                        }
                    }
                    transaction.backup(oldOutputFiles)
                }

                val usesKotlin = sources.kotlin.isNotEmpty()
                if (usesKotlin && toolchain.kotlinHome.isNullOrBlank()) {
                    throw BuildEngineException("O módulo '${module.id}' contém Kotlin, mas o Kotlin não está instalado.")
                }
                val kotlinHome = toolchain.kotlinHome?.takeIf(String::isNotBlank)?.let(::File)
                if (kotlinDirty.isNotEmpty()) {
                    val activeKotlinHome = requireNotNull(kotlinHome)
                    val kotlinCompiler = File(activeKotlinHome, "lib/kotlin-compiler.jar")
                    val kotlinPreloader = File(activeKotlinHome, "lib/kotlin-preloader.jar")
                    if (!kotlinCompiler.isFile || !kotlinPreloader.isFile) {
                        throw BuildEngineException("O toolchain Kotlin está incompleto para o módulo '${module.id}'.")
                    }
                    kotlinStage.mkdirs()
                    val activeKotlinDirectories = if (fullRebuild) emptyList() else kotlinClassDirectories(kotlinClassesDirectory)
                    val usesCompose = kotlinDirty.any { it.readText().contains("androidx.compose") } ||
                        (!fullRebuild && sources.kotlin.any { it.readText().contains("androidx.compose") })
                    val groupName = "ic-${sha256(module.id + configurationFingerprint + kotlinDirty.joinToString { it.canonicalPath + sourceFingerprints[it.canonicalPath] } + System.nanoTime()).take(24)}"
                    kotlinGroupName = groupName
                    val kotlinModuleName = "amatch_$groupName"
                    val config = KotlinToolchainConfig(
                        javaPath = toolchain.javaPath,
                        kotlinHome = activeKotlinHome.absolutePath,
                        classpathJars = listOfNotNull(toolchain.androidJarPath) + compileClasspath +
                            listOf(javaClassesDirectory.absolutePath) + activeKotlinDirectories.map { it.absolutePath },
                        composeCompilerPluginJar = if (usesCompose) toolchain.composeCompilerPluginJar else null,
                        classOutputDir = kotlinStage.absolutePath,
                        javaSourceStubs = sources.java.map { it.absolutePath },
                        moduleName = if (fullRebuild) module.id else kotlinModuleName,
                        friendPaths = activeKotlinDirectories.map { it.absolutePath } + kotlinStage.absolutePath,
                    )
                    val task = CompileTask(
                        id = "qbuild:${module.id}:kotlin",
                        language = Language.KOTLIN,
                        sourcePath = kotlinDirty.first().absolutePath,
                        outputPath = File(kotlinStage, "qbuild-kotlin.class").absolutePath,
                    )
                    val started = System.nanoTime()
                    val result = processRunner.run(
                        KotlinCompileCommandBuilder.build(task, config, kotlinDirty.map { it.absolutePath }), root,
                    )
                    steps += PipelineStepResult(
                        "qbuild-kotlin:${module.id}", result.succeeded,
                        buildString {
                            append("Ficheiros Kotlin recompilados: ")
                            append(kotlinDirty.joinToString { it.relativeTo(root).invariantSeparatorsPath })
                            append("; reutilizados: ").append((sources.kotlin.size - kotlinDirty.size).coerceAtLeast(0))
                            val diagnostics = if (result.succeeded) result.stdout else result.stderr
                            if (diagnostics.isNotBlank()) append("\n").append(diagnostics)
                        },
                        status = if (result.succeeded) "RECOMPILED" else "FAILED",
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                    )
                    if (!result.succeeded) {
                        transaction.restore()
                        return QBuildCompilationResult(steps, outputs)
                    }
                } else if (sources.kotlin.isNotEmpty()) {
                    steps += PipelineStepResult(
                        "qbuild-cache-hit:${module.id}:kotlin", true,
                        "Kotlin sem alterações; ${sources.kotlin.size} ficheiro(s) e respetivas classes reutilizados.",
                        status = "UP-TO-DATE",
                    )
                } else if (previous?.sourceFingerprints?.keys?.any { it.endsWith(".kt") } == true) {
                    steps += PipelineStepResult(
                        "qbuild-remove:${module.id}:kotlin", true,
                        "Fontes Kotlin removidas; artefactos anteriores invalidados.", "INVALIDATED",
                    )
                }

                if (javaDirty.isNotEmpty()) {
                    javaStage.mkdirs()
                    val kotlinForJava = if (kotlinDirty.isNotEmpty()) {
                        listOf(kotlinStage) + if (fullRebuild) emptyList() else kotlinClassDirectories(kotlinClassesDirectory)
                    } else if (fullRebuild) emptyList() else kotlinClassDirectories(kotlinClassesDirectory)
                    val javaConfig = JavaToolchainConfig(
                        javaPath = toolchain.javaPath,
                        androidJarPath = toolchain.androidJarPath,
                        classOutputDir = javaStage.absolutePath,
                        classpathJars = compileClasspath + kotlinForJava.map { it.absolutePath } + javaClassesDirectory.absolutePath,
                    )
                    val task = CompileTask(
                        id = "qbuild:${module.id}:java",
                        language = Language.JAVA,
                        sourcePath = javaDirty.first().absolutePath,
                        outputPath = File(javaStage, "qbuild-java.class").absolutePath,
                    )
                    val started = System.nanoTime()
                    val result = processRunner.run(
                        JavaCompileCommandBuilder.build(task, javaConfig, javaDirty.map { it.absolutePath }), root,
                    )
                    steps += PipelineStepResult(
                        "qbuild-java:${module.id}", result.succeeded,
                        buildString {
                            append("Ficheiros Java recompilados: ")
                            append(javaDirty.joinToString { it.relativeTo(root).invariantSeparatorsPath })
                            append("; reutilizados: ").append((sources.java.size - javaDirty.size).coerceAtLeast(0))
                            val diagnostics = if (result.succeeded) result.stdout else result.stderr
                            if (diagnostics.isNotBlank()) append("\n").append(diagnostics)
                        },
                        status = if (result.succeeded) "RECOMPILED" else "FAILED",
                        durationMs = (System.nanoTime() - started) / 1_000_000,
                    )
                    if (!result.succeeded) {
                        transaction.restore()
                        return QBuildCompilationResult(steps, outputs)
                    }
                } else if (sources.java.isNotEmpty()) {
                    steps += PipelineStepResult(
                        "qbuild-cache-hit:${module.id}:java", true,
                        "Java sem alterações; ${sources.java.size} ficheiro(s) e respetivas classes reutilizados.",
                        status = "UP-TO-DATE",
                    )
                } else if (previous?.sourceFingerprints?.keys?.any { it.endsWith(".java") } == true) {
                    steps += PipelineStepResult(
                        "qbuild-remove:${module.id}:java", true,
                        "Fontes Java removidas; artefactos anteriores invalidados.", "INVALIDATED",
                    )
                }

                val outputsBySource = previous?.outputsBySource.orEmpty().mapValues { it.value.toMutableList() }.toMutableMap()
                val outputRootBySource = previous?.outputRootBySource.orEmpty().toMutableMap()
                (dirty + removed).forEach { source ->
                    outputsBySource.remove(source)
                    outputRootBySource.remove(source)
                }

                if (fullRebuild) {
                    val kotlinOwnership = JvmClassOutputOwnership.map(kotlinStage, sources.kotlin)
                    val javaOwnership = JvmClassOutputOwnership.map(javaStage, sources.java)
                    if (kotlinDirty.isNotEmpty()) {
                        moveDirectoryContents(kotlinStage, kotlinClassesDirectory)
                        kotlinOwnership.forEach { (source, files) ->
                            outputsBySource[source] = files.map { File(kotlinClassesDirectory, it.relativeTo(kotlinStage).invariantSeparatorsPath).absolutePath }.toMutableList()
                            outputRootBySource[source] = kotlinClassesDirectory.absolutePath
                        }
                    }
                    if (javaDirty.isNotEmpty()) {
                        moveClassFiles(javaStage, javaClassesDirectory, transaction)
                        javaOwnership.forEach { (source, files) ->
                            outputsBySource[source] = files.map { File(javaClassesDirectory, it.relativeTo(javaStage).invariantSeparatorsPath).absolutePath }.toMutableList()
                            outputRootBySource[source] = javaClassesDirectory.absolutePath
                        }
                    }
                } else {
                    if (kotlinDirty.isNotEmpty()) {
                        val committedGroup = File(kotlinClassesDirectory, requireNotNull(kotlinGroupName))
                        committedGroup.parentFile?.mkdirs()
                        val ownership = JvmClassOutputOwnership.map(kotlinStage, kotlinDirty)
                        moveDirectory(kotlinStage, committedGroup)
                        transaction.trackCreatedDirectory(committedGroup)
                        ownership.forEach { (source, files) ->
                            outputsBySource[source] = files.map { File(committedGroup, it.relativeTo(kotlinStage).invariantSeparatorsPath).absolutePath }.toMutableList()
                            outputRootBySource[source] = committedGroup.absolutePath
                        }
                    }
                    if (javaDirty.isNotEmpty()) {
                        val ownership = JvmClassOutputOwnership.map(javaStage, javaDirty)
                        moveClassFiles(javaStage, javaClassesDirectory, transaction)
                        ownership.forEach { (source, files) ->
                            outputsBySource[source] = files.map { File(javaClassesDirectory, it.relativeTo(javaStage).invariantSeparatorsPath).absolutePath }.toMutableList()
                            outputRootBySource[source] = javaClassesDirectory.absolutePath
                        }
                    }
                }

                // The Kotlin metadata sidecar is retained only while at least one source owns outputs in that directory.
                cleanupUnusedKotlinOutputGroups(kotlinClassesDirectory, outputRootBySource.values.toSet(), transaction)
                kotlinClassesDirectory.mkdirs()
                javaClassesDirectory.mkdirs()
                val newState = JvmIncrementalState(
                    configurationFingerprint = configurationFingerprint,
                    sourceFingerprints = sourceFingerprints,
                    dependencies = dependencyGraph,
                    outputsBySource = outputsBySource.mapValues { (_, files) -> files.distinct() },
                    outputRootBySource = outputRootBySource,
                )
                store.write(newState)
                outputsCommitted = true
                transaction.commit()
                if (sources.kotlin.isNotEmpty()) {
                    runCatching { cache.markTaskSuccessful(kotlinTaskKey, kotlinFingerprint, listOf(kotlinClassesDirectory)) }
                } else runCatching { cache.invalidateTask(kotlinTaskKey) }
                if (sources.java.isNotEmpty()) {
                    runCatching { cache.markTaskSuccessful(javaTaskKey, javaFingerprint, listOf(javaClassesDirectory)) }
                } else runCatching { cache.invalidateTask(javaTaskKey) }

                outputs[module.id] = QBuildModuleOutput(
                    module.id, classesDirectory, sources, moduleRoot, kotlinClassesDirectory, javaClassesDirectory,
                )
            } catch (exception: Exception) {
                if (!outputsCommitted) transaction.restore()
                throw exception
            } finally {
                stagingRoot.deleteRecursively()
            }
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
                            val kotlinRoot = File(outputRoot, dependency.id + "/classes/kotlin")
                            kotlinClassDirectories(kotlinRoot) +
                                listOf(File(outputRoot, dependency.id + "/classes/java")).filter { it.isDirectory }
                        }
                        visit(dependency)
                    }
                }
        }

        visit(module)
        return classpath.filter { it.isDirectory }.distinctBy { it.canonicalPath }
    }

    private fun affectedSources(changed: Collection<String>, graph: Map<String, Set<String>>): Set<String> {
        val consumersByDependency = linkedMapOf<String, MutableSet<String>>()
        graph.forEach { (consumer, dependencies) ->
            dependencies.forEach { dependency -> consumersByDependency.getOrPut(dependency, ::linkedSetOf) += consumer }
        }
        val affected = changed.toMutableSet()
        val queue = ArrayDeque(changed)
        while (queue.isNotEmpty()) {
            consumersByDependency[queue.removeFirst()].orEmpty().forEach { consumer ->
                if (affected.add(consumer)) queue.addLast(consumer)
            }
        }
        return affected
    }

    private fun kotlinClassDirectories(root: File): List<File> = buildList {
        if (root.isDirectory) add(root)
        root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("ic-") }
            .sortedBy { it.name }.forEach(::add)
    }

    private fun gradleConfigurationFiles(workspaceRoot: File, moduleRoot: File): List<File> {
        val trackedNames = setOf(
            "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
            "gradle.properties", "libs.versions.toml", "gradle-wrapper.properties",
        )
        return (listOf(workspaceRoot, moduleRoot).distinctBy { it.canonicalPath }).flatMap { base ->
            if (!base.isDirectory) emptyList() else buildList {
                base.listFiles().orEmpty().filter { it.isFile && it.name in trackedNames }.forEach(::add)
                File(base, "gradle").takeIf(File::isDirectory)?.walkTopDown()
                    ?.filter { file -> file.isFile && (file.name == "gradle-wrapper.properties" || file.extension == "toml") }
                    ?.forEach(::add)
            }
        }.distinctBy { it.canonicalPath }.sortedBy { it.canonicalPath }
    }

    private fun moveDirectoryContents(source: File, destination: File) {
        destination.mkdirs()
        source.walkTopDown().filter(File::isFile).forEach { file ->
            val target = File(destination, file.relativeTo(source).invariantSeparatorsPath)
            target.parentFile?.mkdirs()
            java.nio.file.Files.move(file.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun moveDirectory(source: File, destination: File) {
        destination.parentFile?.mkdirs()
        java.nio.file.Files.move(source.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    private fun moveClassFiles(source: File, destination: File, transaction: JvmOutputTransaction) {
        destination.mkdirs()
        source.walkTopDown().filter(File::isFile).forEach { file ->
            val target = File(destination, file.relativeTo(source).invariantSeparatorsPath)
            target.parentFile?.mkdirs()
            if (target.isFile) transaction.backup(listOf(target))
            java.nio.file.Files.move(file.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            transaction.trackCreatedFile(target)
        }
    }

    private fun cleanupUnusedKotlinOutputGroups(
        root: File,
        activeRoots: Set<String>,
        transaction: JvmOutputTransaction,
    ) {
        root.listFiles().orEmpty().filter { child ->
            child.isDirectory && child.name.startsWith("ic-") && child.canonicalPath !in activeRoots
        }.forEach(transaction::removeDirectory)
    }
}

private val QBuildModuleOutput.classDirectories: List<File>
    get() = buildList {
        if (kotlinClassesDirectory.isDirectory) add(kotlinClassesDirectory)
        kotlinClassesDirectory.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("ic-") }
            .sortedBy { it.name }.forEach(::add)
        if (javaClassesDirectory.isDirectory) add(javaClassesDirectory)
    }
