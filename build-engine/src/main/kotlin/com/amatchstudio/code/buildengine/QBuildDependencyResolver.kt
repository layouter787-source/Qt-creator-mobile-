package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildDependencyScope
import com.amatchstudio.code.projectmodel.BuildModule
import java.io.File

data class QBuildAarDependency(
    val source: String,
    val scope: String,
    val contents: AarArtifactContents,
)

data class QBuildResolvedModuleDependencies(
    val moduleId: String,
    val compileClasspath: List<File>,
    val runtimeClasspath: List<File>,
    val aarDependencies: List<QBuildAarDependency>,
    val conflicts: List<MavenVersionConflict>,
)

/**
 * Resolve dependências externas por módulo com visibilidade API/implementation.
 * As dependências compileOnly não seguem para runtime; runtimeOnly não entra
 * no classpath de compilação. Dependências implementation de uma biblioteca
 * não são expostas ao consumidor como dependências de compilação.
 */
class QBuildDependencyResolver(
    private val resolverFactory: (File) -> MavenDependencyResolver = { MavenDependencyResolver(it) },
) {
    private data class LocalDependency(val file: File, val scope: String)
    private data class CollectedDependencies(
        val maven: List<MavenDependencyRequest>,
        val files: List<LocalDependency>,
    )

    fun resolve(
        workspaceRoot: File,
        plan: ModuleBuildPlan,
        cacheDirectory: File,
    ): List<QBuildResolvedModuleDependencies> {
        val root = workspaceRoot.canonicalFile
        // Compilar e executar pedem quase sempre o mesmo grafo, e os módulos partilham dependências.
        val resolutions = HashMap<List<MavenDependencyRequest>, MavenResolutionResult>()
        val extractedAars = HashMap<String, AarArtifactContents>()
        val aarKeys = HashMap<File, String>()
        fun resolveOnce(requests: List<MavenDependencyRequest>) =
            resolutions.getOrPut(requests) { resolveMaven(cacheDirectory, requests).also { aarKeys += it.hashes }.result }
        val modulesById = plan.orderedModules.associateBy { it.id }

        return plan.orderedModules.map { module ->
            val compileInputs = collect(module, modulesById, root, forRuntime = false)
            val runtimeInputs = collect(module, modulesById, root, forRuntime = true)

            val compileResult = resolveOnce(compileInputs.maven)
            val runtimeResult = resolveOnce(runtimeInputs.maven)

            val compileClasspath = mutableListOf<File>()
            val runtimeClasspath = mutableListOf<File>()
            val aarDependencies = mutableListOf<QBuildAarDependency>()

            fun aarContents(file: File): AarArtifactContents {
                val key = aarKeys.getOrPut(file) { sha256Of(file) }
                return extractedAars.getOrPut(key) {
                    val output = File(File(cacheDirectory, "aar"), key)
                    // O nome da pasta é o hash do AAR: uma extração completa nunca fica desatualizada.
                    val ready = File(output.path + ".ready")
                    if (ready.isFile) return@getOrPut AarArtifactExtractor.describe(output)
                    output.deleteRecursively()
                    AarArtifactExtractor.extract(file, output).also { ready.createNewFile() }
                }
            }

            fun addMavenCompile(artifact: MavenResolvedArtifact) {
                when (artifact.extension) {
                    "jar" -> if (artifact.scope == "compile" || artifact.scope == "provided") {
                        compileClasspath += artifact.file
                    }
                    "aar" -> {
                        val contents = aarContents(artifact.file)
                        if (artifact.scope == "compile" || artifact.scope == "provided") {
                            compileClasspath += contents.classJars
                        }
                    }
                    "pom" -> Unit
                    else -> throw BuildEngineException("Artefacto Maven não suportado: " + artifact.file.name)
                }
            }

            fun addMavenRuntime(artifact: MavenResolvedArtifact) {
                when (artifact.extension) {
                    "jar" -> if (artifact.scope == "compile" || artifact.scope == "runtime") {
                        runtimeClasspath += artifact.file
                    }
                    "aar" -> {
                        val contents = aarContents(artifact.file)
                        if (artifact.scope == "compile" || artifact.scope == "runtime") {
                            runtimeClasspath += contents.classJars
                            aarDependencies += QBuildAarDependency(
                                artifact.coordinate.group + ":" + artifact.coordinate.artifact + ":" + artifact.coordinate.version,
                                artifact.scope,
                                contents,
                            )
                        }
                    }
                    "pom" -> Unit
                    else -> throw BuildEngineException("Artefacto Maven não suportado: " + artifact.file.name)
                }
            }

            compileResult.artifacts.forEach(::addMavenCompile)
            runtimeResult.artifacts.forEach(::addMavenRuntime)

            fun addLocalCompile(local: LocalDependency) {
                when (local.file.extension.lowercase()) {
                    "jar" -> if (local.scope == "compile" || local.scope == "provided") compileClasspath += local.file
                    "aar" -> {
                        val contents = aarContents(local.file)
                        if (local.scope == "compile" || local.scope == "provided") compileClasspath += contents.classJars
                    }
                    else -> throw BuildEngineException(
                        "Dependência local deve ser JAR ou AAR: " + local.file.relativeTo(root).path
                    )
                }
            }

            fun addLocalRuntime(local: LocalDependency) {
                when (local.file.extension.lowercase()) {
                    "jar" -> if (local.scope == "compile" || local.scope == "runtime") runtimeClasspath += local.file
                    "aar" -> {
                        val contents = aarContents(local.file)
                        if (local.scope == "compile" || local.scope == "runtime") {
                            runtimeClasspath += contents.classJars
                            aarDependencies += QBuildAarDependency(
                                local.file.relativeTo(root).path,
                                local.scope,
                                contents,
                            )
                        }
                    }
                    else -> throw BuildEngineException(
                        "Dependência local deve ser JAR ou AAR: " + local.file.relativeTo(root).path
                    )
                }
            }

            compileInputs.files.forEach(::addLocalCompile)
            runtimeInputs.files.forEach(::addLocalRuntime)

            QBuildResolvedModuleDependencies(
                module.id,
                compileClasspath.distinctBy { it.canonicalPath },
                runtimeClasspath.distinctBy { it.canonicalPath },
                aarDependencies.distinctBy { it.source + ":" + it.scope },
                (compileResult.conflicts + runtimeResult.conflicts).distinct(),
            )
        }
    }

    private fun collect(
        rootModule: BuildModule,
        modulesById: Map<String, BuildModule>,
        workspaceRoot: File,
        forRuntime: Boolean,
    ): CollectedDependencies {
        val maven = mutableListOf<MavenDependencyRequest>()
        val files = mutableListOf<LocalDependency>()
        val visited = mutableSetOf<String>()

        fun visit(current: BuildModule, isRoot: Boolean, inheritedRuntime: Boolean) {
            val visitKey = current.id + ":" + isRoot + ":" + inheritedRuntime
            if (!visited.add(visitKey)) return

            current.dependencies.forEach { dependency ->
                val scope = dependency.scope
                val include = if (forRuntime) {
                    scope != BuildDependencyScope.COMPILE_ONLY
                } else if (isRoot) {
                    scope != BuildDependencyScope.RUNTIME_ONLY
                } else {
                    scope == BuildDependencyScope.API
                }
                if (!include) return@forEach

                val dependencyIsRuntime = inheritedRuntime || scope == BuildDependencyScope.RUNTIME_ONLY
                when (dependency.kind) {
                    BuildDependencyKind.PROJECT -> {
                        val target = modulesById[dependency.notation]
                            ?: throw BuildEngineException("Módulo fora do plano QBuild: " + dependency.notation)
                        visit(target, false, dependencyIsRuntime)
                    }
                    BuildDependencyKind.MAVEN -> {
                        val parts = dependency.notation.split(':')
                        if (parts.size != 3) {
                            throw BuildEngineException(
                                "Coordenada Maven inválida no módulo " + current.id + ": " + dependency.notation
                            )
                        }
                        val artifactScope = when {
                            !forRuntime && scope == BuildDependencyScope.COMPILE_ONLY -> "provided"
                            forRuntime && dependencyIsRuntime -> "runtime"
                            else -> "compile"
                        }
                        maven += MavenDependencyRequest(
                            MavenCoordinate(parts[0], parts[1], parts[2]),
                            scope = artifactScope,
                        )
                    }
                    BuildDependencyKind.FILE -> {
                        val file = File(File(workspaceRoot, current.path), dependency.notation).canonicalFile
                        if (!file.toPath().startsWith(workspaceRoot.toPath())) {
                            throw BuildEngineException("Dependência local sai do workspace: " + dependency.notation)
                        }
                        if (!file.isFile) {
                            throw BuildEngineException("Dependência local não encontrada: " + file.relativeTo(workspaceRoot).path)
                        }
                        val fileScope = when {
                            !forRuntime && scope == BuildDependencyScope.COMPILE_ONLY -> "provided"
                            forRuntime && dependencyIsRuntime -> "runtime"
                            else -> "compile"
                        }
                        files += LocalDependency(file, fileScope)
                    }
                }
            }
        }

        visit(rootModule, true, false)
        return CollectedDependencies(maven, files)
    }

    private fun resolveMaven(cacheDirectory: File, roots: List<MavenDependencyRequest>): ResolutionStore.Entry {
        if (roots.isEmpty()) return ResolutionStore.Entry(MavenResolutionResult(emptyList(), emptyList()), emptyMap())
        val resolver = resolverFactory(cacheDirectory)
        val store = ResolutionStore(File(cacheDirectory, "resolutions"))
        val key = ResolutionStore.key(resolver, roots)
        return store.load(key) ?: store.save(key, resolver.resolve(roots))
    }
}
