package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.BuildDependencyKind
import com.qtcreatormobile.projectmodel.BuildDependencyScope
import com.qtcreatormobile.projectmodel.BuildModule
import java.io.File
import java.security.MessageDigest

data class QBuildAarDependency(
    val source: String,
    val scope: String,
    val contents: AarArtifactContents,
)

data class QBuildResolvedModuleDependencies(
    val moduleId: String,
    /** JARs e classes.jar de AARs necessários durante javac/kotlinc. */
    val compileClasspath: List<File>,
    /** JARs e classes.jar que entram no D8/runtime; compileOnly fica de fora. */
    val runtimeClasspath: List<File>,
    /** AARs completos que o futuro merge de resources/manifests deve consumir. */
    val aarDependencies: List<QBuildAarDependency>,
    val conflicts: List<MavenVersionConflict>,
)

/**
 * Constrói dependências externas por módulo a partir do grafo QBuild.
 * Não compila módulos nem faz merge Android ainda; entrega classpaths e payloads
 * AAR já extraídos, com escopos distintos para a etapa de compilação/empacotamento.
 */
class QBuildDependencyResolver(
    private val resolverFactory: (File) -> MavenDependencyResolver = { MavenDependencyResolver(it) },
) {
    private data class LocalDependency(val file: File, val scope: String)

    fun resolve(
        workspaceRoot: File,
        plan: ModuleBuildPlan,
        cacheDirectory: File,
    ): List<QBuildResolvedModuleDependencies> {
        val root = workspaceRoot.canonicalFile
        val modulesById = plan.orderedModules.associateBy { it.id }

        return plan.orderedModules.map { module ->
            val mavenRoots = mutableListOf<MavenDependencyRequest>()
            val localFiles = mutableListOf<LocalDependency>()
            val visited = mutableSetOf<String>()

            fun visit(moduleId: String, inheritedScope: String) {
                val key = moduleId + ":" + inheritedScope
                if (!visited.add(key)) return
                val current = modulesById[moduleId]
                    ?: throw BuildEngineException("Módulo fora do plano QBuild: " + moduleId)

                current.dependencies.forEach { dependency ->
                    val declaredScope = dependency.scope.toMavenScope()
                    val effectiveScope = combineScopes(inheritedScope, declaredScope) ?: return@forEach
                    when (dependency.kind) {
                        BuildDependencyKind.PROJECT -> visit(dependency.notation, effectiveScope)
                        BuildDependencyKind.MAVEN -> {
                            val parts = dependency.notation.split(':')
                            if (parts.size != 3) {
                                throw BuildEngineException("Coordenada Maven inválida no módulo " + current.id + ": " + dependency.notation)
                            }
                            mavenRoots += MavenDependencyRequest(
                                MavenCoordinate(parts[0], parts[1], parts[2]),
                                scope = effectiveScope,
                            )
                        }
                        BuildDependencyKind.FILE -> {
                            val file = File(File(root, current.path), dependency.notation).canonicalFile
                            if (!file.toPath().startsWith(root.toPath())) {
                                throw BuildEngineException("Dependência local sai do workspace: " + dependency.notation)
                            }
                            if (!file.isFile) {
                                throw BuildEngineException("Dependência local não encontrada: " + file.relativeTo(root).path)
                            }
                            localFiles += LocalDependency(file, effectiveScope)
                        }
                    }
                }
            }

            visit(module.id, "compile")

            val mavenResult = if (mavenRoots.isEmpty()) {
                MavenResolutionResult(emptyList(), emptyList())
            } else {
                resolverFactory(cacheDirectory).resolve(mavenRoots)
            }

            val compileClasspath = mutableListOf<File>()
            val runtimeClasspath = mutableListOf<File>()
            val aarDependencies = mutableListOf<QBuildAarDependency>()

            fun addJar(file: File, scope: String) {
                if (scope == "compile" || scope == "provided") compileClasspath += file
                if (scope == "compile" || scope == "runtime") runtimeClasspath += file
            }

            fun extractAar(file: File, scope: String, sourceLabel: String) {
                val digest = sha256(file)
                val output = File(File(cacheDirectory, "aar"), digest)
                val contents = AarArtifactExtractor.extract(file, output)
                contents.classJars.forEach { addJar(it, scope) }
                aarDependencies += QBuildAarDependency(sourceLabel, scope, contents)
            }

            mavenResult.artifacts.forEach { artifact ->
                when (artifact.extension) {
                    "jar" -> addJar(artifact.file, artifact.scope)
                    "aar" -> extractAar(artifact.file, artifact.scope, artifact.coordinate.toString())
                    "pom" -> Unit
                    else -> throw BuildEngineException("Artefacto Maven não suportado: " + artifact.file.name)
                }
            }

            localFiles.forEach { local ->
                when (local.file.extension.lowercase()) {
                    "jar" -> addJar(local.file, local.scope)
                    "aar" -> extractAar(local.file, local.scope, local.file.relativeTo(root).path)
                    else -> throw BuildEngineException(
                        "Dependência local deve ser JAR ou AAR: " + local.file.relativeTo(root).path
                    )
                }
            }

            QBuildResolvedModuleDependencies(
                module.id,
                compileClasspath.distinctBy { it.canonicalPath },
                runtimeClasspath.distinctBy { it.canonicalPath },
                aarDependencies.distinctBy { it.source + ":" + it.scope },
                mavenResult.conflicts,
            )
        }
    }

    private fun BuildDependencyScope.toMavenScope(): String = when (this) {
        BuildDependencyScope.API, BuildDependencyScope.IMPLEMENTATION -> "compile"
        BuildDependencyScope.COMPILE_ONLY -> "provided"
        BuildDependencyScope.RUNTIME_ONLY -> "runtime"
    }

    private fun combineScopes(inherited: String, declared: String): String? = when {
        inherited == "provided" -> null
        inherited == "runtime" && declared == "provided" -> null
        inherited == "runtime" -> "runtime"
        else -> declared
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}
