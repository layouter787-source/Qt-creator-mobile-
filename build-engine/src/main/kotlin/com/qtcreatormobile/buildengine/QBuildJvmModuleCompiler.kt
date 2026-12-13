package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.BuildDependencyKind
import com.qtcreatormobile.projectmodel.BuildModule
import com.qtcreatormobile.projectmodel.Language
import java.io.File

data class QBuildJvmToolchain(
    val javaPath: String,
    val androidJarPath: String? = null,
    val kotlinHome: String? = null,
    val composeCompilerPluginJar: String? = null,
)

data class QBuildModuleOutput(
    val moduleId: String,
    val classesDirectory: File,
    val sources: QBuildModuleSources,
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
    ): QBuildCompilationResult {
        val dependencyByModule = dependencies.associateBy { it.moduleId }
        val moduleById = plan.orderedModules.associateBy { it.id }
        val outputs = linkedMapOf<String, QBuildModuleOutput>()
        val steps = mutableListOf<PipelineStepResult>()
        val root = workspaceRoot.canonicalFile

        plan.orderedModules.forEach { module ->
            val sources = QBuildModuleSourceScanner.scan(root, module)
            val classesDirectory = File(outputRoot, module.id + "/classes").canonicalFile
            val canonicalOutputRoot = outputRoot.canonicalFile
            if (!classesDirectory.toPath().startsWith(canonicalOutputRoot.toPath())) {
                throw BuildEngineException("Pasta de saída inválida para o módulo '${module.id}'.")
            }
            classesDirectory.mkdirs()

            val moduleDependencies = dependencyByModule[module.id]
                ?: QBuildResolvedModuleDependencies(module.id, emptyList(), emptyList(), emptyList(), emptyList())
            val projectClasspath = collectProjectClasspath(module, moduleById, outputs, outputRoot)
            val externalClasspath = moduleDependencies.compileClasspath.map { it.absolutePath }
            val compileClasspath = (externalClasspath + projectClasspath.map { it.absolutePath }).distinct()

            if (sources.kotlin.isNotEmpty()) {
                val kotlinHome = toolchain.kotlinHome
                    ?: throw BuildEngineException("O módulo '${module.id}' contém Kotlin, mas o Kotlin não está instalado.")
                val kotlinCompiler = File(kotlinHome, "lib/kotlin-compiler.jar")
                val kotlinPreloader = File(kotlinHome, "lib/kotlin-preloader.jar")
                if (!kotlinCompiler.isFile || !kotlinPreloader.isFile) {
                    throw BuildEngineException("O toolchain Kotlin está incompleto para o módulo '${module.id}'.")
                }

                val usesCompose = sources.kotlin.any { it.readText().contains("androidx.compose") }
                val config = KotlinToolchainConfig(
                    javaPath = toolchain.javaPath,
                    kotlinHome = kotlinHome,
                    classpathJars = listOfNotNull(toolchain.androidJarPath) + compileClasspath,
                    composeCompilerPluginJar = if (usesCompose) toolchain.composeCompilerPluginJar else null,
                    classOutputDir = classesDirectory.absolutePath,
                    javaSourceStubs = sources.java.map { it.absolutePath },
                )
                val task = CompileTask(
                    id = "qbuild:${module.id}:kotlin",
                    language = Language.KOTLIN,
                    sourcePath = sources.kotlin.first().absolutePath,
                    outputPath = File(classesDirectory, "qbuild-kotlin.class").absolutePath,
                )
                val command = KotlinCompileCommandBuilder.build(task, config, sources.kotlin.map { it.absolutePath })
                val result = processRunner.run(command, root)
                steps += PipelineStepResult(
                    "qbuild-kotlin:${module.id}",
                    result.succeeded,
                    if (result.succeeded) result.stdout else result.stderr,
                )
                if (!result.succeeded) return QBuildCompilationResult(steps, outputs)
            }

            if (sources.java.isNotEmpty()) {
                val config = JavaToolchainConfig(
                    javaPath = toolchain.javaPath,
                    androidJarPath = toolchain.androidJarPath,
                    classOutputDir = classesDirectory.absolutePath,
                    classpathJars = compileClasspath,
                )
                val task = CompileTask(
                    id = "qbuild:${module.id}:java",
                    language = Language.JAVA,
                    sourcePath = sources.java.first().absolutePath,
                    outputPath = File(classesDirectory, "qbuild-java.class").absolutePath,
                )
                val command = JavaCompileCommandBuilder.build(task, config, sources.java.map { it.absolutePath })
                val result = processRunner.run(command, root)
                steps += PipelineStepResult(
                    "qbuild-java:${module.id}",
                    result.succeeded,
                    if (result.succeeded) result.stdout else result.stderr,
                )
                if (!result.succeeded) return QBuildCompilationResult(steps, outputs)
            }

            outputs[module.id] = QBuildModuleOutput(module.id, classesDirectory, sources)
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
                .filter { it.kind == BuildDependencyKind.PROJECT }
                .map { modulesById[it.notation] ?: throw BuildEngineException("Dependência de módulo ausente: ${it.notation}") }
                .sortedBy { it.id }
                .forEach { dependency ->
                    if (visited.add(dependency.id)) {
                        classpath += outputs[dependency.id]?.classesDirectory
                            ?: File(outputRoot, dependency.id + "/classes")
                        visit(dependency)
                    }
                }
        }

        visit(module)
        return classpath.filter { it.isDirectory }.distinctBy { it.canonicalPath }
    }
}
