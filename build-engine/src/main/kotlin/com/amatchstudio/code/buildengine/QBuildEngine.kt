package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildWorkspace
import com.amatchstudio.code.projectmodel.BuildWorkspaceLoader
import java.io.File

data class QBuildWorkspaceBuildResult(
    val workspace: BuildWorkspace,
    val plan: ModuleBuildPlan,
    val dependencies: List<QBuildResolvedModuleDependencies>,
    val compilation: QBuildCompilationResult,
) {
    /** True significa apenas que a fase JVM dos módulos foi concluída, não que há um APK. */
    val jvmCompilationSucceeded: Boolean get() = compilation.succeeded

    /** Indica se ainda existem etapas de plataforma que impedem afirmar que o APK está pronto. */
    val hasPendingAndroidPackagingInputs: Boolean
        get() = compilation.moduleOutputs.values.any { output ->
            output.sources.c.isNotEmpty() ||
                output.sources.cpp.isNotEmpty() ||
                output.sources.manifest != null ||
                output.sources.resourcesDirectory != null ||
                output.sources.assetsDirectory != null ||
                output.sources.java.isNotEmpty() ||
                output.sources.kotlin.isNotEmpty()
        }

    /** Esta etapa do QBuild ainda não produz nem assina APKs. */
    val apkProduced: Boolean get() = false
}

/**
 * Fachada backend do QBuild: manifesto -> grafo -> dependências -> compilação JVM.
 *
 * Mantém a construção do workspace QBuild separada do ProjectBuilder legado até
 * o merge AAPT2/manifest/resources, link NDK, D8 e assinatura estarem implementados.
 */
class QBuildEngine(
    private val processRunner: ProcessRunner,
    private val dependencyResolver: QBuildDependencyResolver = QBuildDependencyResolver(),
    private val moduleCompiler: QBuildJvmModuleCompiler = QBuildJvmModuleCompiler(processRunner),
) {
    fun compileNativeModules(
        compilation: QBuildCompilationResult,
        ndkConfig: NdkConfig,
        outputDirectory: File,
        moduleDependencies: Map<String, List<String>> = emptyMap(),
    ): QBuildNativeCompilationResult {
        if (!compilation.succeeded) {
            throw BuildEngineException("A compilação JVM falhou; as bibliotecas nativas não podem avançar.")
        }
        return QBuildNativeModuleCompiler(processRunner).compile(
            compilation.moduleOutputs,
            ndkConfig,
            outputDirectory,
            moduleDependencies,
        )
    }

    fun compileJvmModules(
        workspaceRoot: File,
        applicationModuleId: String,
        toolchain: QBuildJvmToolchain,
        outputDirectory: File = File(workspaceRoot, "build/qbuild"),
        dependencyCacheDirectory: File = File(workspaceRoot, ".qbuild/cache"),
        generatedJavaSources: Map<String, List<File>> = emptyMap(),
        preResolvedDependencies: List<QBuildResolvedModuleDependencies>? = null,
        /** Projetos simples não têm ficheiro de workspace: a app descreve-o em memória. */
        workspace: BuildWorkspace = BuildWorkspaceLoader.loadFromFile(File(workspaceRoot, BuildWorkspaceLoader.FILE_NAME)),
    ): QBuildWorkspaceBuildResult {
        val plan = ModuleBuildPlanner.plan(workspace, applicationModuleId)
        val dependencies = preResolvedDependencies
            ?: dependencyResolver.resolve(workspaceRoot, plan, dependencyCacheDirectory)
        val compilation = moduleCompiler.compile(
            workspaceRoot,
            plan,
            dependencies,
            toolchain,
            outputDirectory,
            generatedJavaSources,
        )
        return QBuildWorkspaceBuildResult(workspace, plan, dependencies, compilation)
    }
}
