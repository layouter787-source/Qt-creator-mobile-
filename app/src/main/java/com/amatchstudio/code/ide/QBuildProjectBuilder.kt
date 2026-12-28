package com.amatchstudio.code.ide

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import com.amatchstudio.code.buildengine.Aapt2Config
import com.amatchstudio.code.buildengine.Aapt2LinkExecutor
import com.amatchstudio.code.buildengine.ApkAssembler
import com.amatchstudio.code.buildengine.ApkSignerConfig
import com.amatchstudio.code.buildengine.ApkSignerExecutor
import com.amatchstudio.code.buildengine.BuildEngineException
import com.amatchstudio.code.buildengine.BundledKotlin
import com.amatchstudio.code.buildengine.KotlinLibraries
import com.amatchstudio.code.buildengine.D8Config
import com.amatchstudio.code.buildengine.D8Executor
import com.amatchstudio.code.buildengine.DebugKeystoreDefaults
import com.amatchstudio.code.buildengine.DebugKeystoreProvisioner
import com.amatchstudio.code.buildengine.NativeSysroot
import com.amatchstudio.code.buildengine.NdkConfig
import com.amatchstudio.code.buildengine.PackagingLayout
import com.amatchstudio.code.buildengine.PackagingStepResult
import com.amatchstudio.code.buildengine.PipelineStepResult
import com.amatchstudio.code.buildengine.ProjectBuildInputs
import com.amatchstudio.code.buildengine.QBuildCompileCache
import com.amatchstudio.code.buildengine.readCppDependencies
import com.amatchstudio.code.buildengine.cppIncludeCandidates
import com.amatchstudio.code.buildengine.QBuildEngine
import com.amatchstudio.code.buildengine.QBuildJvmToolchain
import com.amatchstudio.code.buildengine.QBuildModuleOutput
import com.amatchstudio.code.buildengine.RealProcessRunner
import com.amatchstudio.code.buildengine.ToolchainLayout
import com.amatchstudio.code.core.NativeCore
import com.amatchstudio.code.projectmodel.AndroidSdkLevels
import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspaceLoader
import com.amatchstudio.code.projectmodel.EntryPoint
import com.amatchstudio.code.projectmodel.Language
import com.amatchstudio.code.projectmodel.ProjectModelLoader
import com.amatchstudio.code.projectmodel.ProjectTemplates
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/**
 * Full Android packaging path for projects that declare amatch.build.yaml.
 * Projects without that file continue through the legacy single-target pipeline.
 */
internal class QBuildProjectBuilder(private val app: Application) {
    fun build(
        projectDir: File,
        variant: BuildVariant,
        signing: SigningSpec?,
        onOutput: (com.amatchstudio.code.buildengine.ProcessOutputEvent) -> Unit,
        onStage: (String) -> Unit,
        started: Long,
    ): BuildOutcome {
        val steps = mutableListOf<PipelineStepResult>()
        fun step(
            name: String,
            succeeded: Boolean,
            log: String,
            status: String = if (succeeded) "RECOMPILED" else "FAILED",
            durationMs: Long = 0L,
        ) {
            steps += PipelineStepResult(name, succeeded, log, status, durationMs)
            onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                "TASK_STATUS", "[$status] $name (${durationMs} ms): $log",
            ))
            if (!succeeded) throw BuildEngineException("$name: $log")
        }
        fun stage(message: String) = onStage(message)

        return try {
            val root = projectDir.canonicalFile
            val model = ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(root))
            val target = model.targets.firstOrNull() ?: error("O projeto precisa de pelo menos um target.")
            require(target.minSdk in AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK) {
                "minSdk deve estar entre API ${AndroidSdkLevels.MIN_API} e ${AndroidSdkLevels.COMPILE_SDK}."
            }
            require(target.compileSdk in target.targetSdk..AndroidSdkLevels.COMPILE_SDK) {
                "compileSdk deve estar entre o targetSdk e a API ${AndroidSdkLevels.COMPILE_SDK}, a plataforma incluída."
            }
            require(target.targetSdk in target.minSdk..target.compileSdk) {
                "targetSdk deve estar entre minSdk e compileSdk."
            }
            if (variant == BuildVariant.RELEASE) requireNotNull(signing) {
                "Para o build Release escolha uma chave de assinatura."
            }

            stage("A ler workspace QBuild")
            val workspace = BuildWorkspaceLoader.fileFor(root).takeIf(File::isFile)?.let(BuildWorkspaceLoader::loadFromFile)
                ?: ProjectLibraries.workspaceFor(root, model.name, model.packageName, target.minSdk)
            val appModules = workspace.modules.filter { it.type == BuildModuleType.ANDROID_APP }
            require(appModules.size == 1) {
                "O QBuild exige exatamente um módulo android-app por APK. Encontrados: ${appModules.size}."
            }
            val appModule = appModules.single()
            val appMinSdk = appModule.minSdk ?: target.minSdk
            require(appMinSdk in AndroidSdkLevels.MIN_API..target.compileSdk) {
                "minSdk inválido no módulo '${appModule.id}': $appMinSdk."
            }
            require(appMinSdk <= target.targetSdk) {
                "O minSdk do módulo '${appModule.id}' não pode ser superior ao targetSdk."
            }

            ProjectTemplates.ensureDefaultLauncherIcons(root)
            val toolchain = File(app.filesDir, "toolchain")
            File(app.filesDir, "jdk/tmp").mkdirs() // pasta temporária do OpenJDK
            val javaRoot = File(toolchain, ToolchainLayout.subdirFor(Language.JAVA))
            val cppRoot = File(toolchain, ToolchainLayout.subdirFor(Language.CPP))
            val kotlinRoot = File(toolchain, ToolchainLayout.subdirFor(Language.KOTLIN))
            val packagingRoot = File(toolchain, PackagingLayout.SUBDIR)
            val java = File(javaRoot, PackagingLayout.JAVA_BINARY)
            val androidJar = File(packagingRoot, PackagingLayout.ANDROID_JAR)
            val d8Jar = File(packagingRoot, PackagingLayout.D8_JAR)
            val signerJar = File(packagingRoot, PackagingLayout.APKSIGNER_JAR)
            val aapt2 = File(packagingRoot, PackagingLayout.AAPT2_BINARY)
            require(aapt2.isFile) { "As ferramentas Android ainda não estão instaladas. Abra Definições > SDK e compiladores." }
            require(androidJar.isFile) { "android.jar ausente. Reinstale a plataforma Android em Definições." }

            val qbuildOutput = File(root, "build/qbuild")
            val buildDir = File(root, "build")
            buildDir.mkdirs()
            val process = RealProcessRunner(com.amatchstudio.code.buildengine.ProcessOutputListener(onOutput))
            val aaptConfig = Aapt2Config(aapt2.absolutePath, androidJar.absolutePath, model.versionCode, model.version)
            val ndk = NdkConfig(
                File(cppRoot, "usr/bin/clang").absolutePath,
                NativeSysroot.resolve(cppRoot).absolutePath,
                apiLevel = appMinSdk,
            )

            stage("A preparar manifesto, recursos e R.java")
            val kotlinModulePlan = com.amatchstudio.code.buildengine.ModuleBuildPlanner.plan(workspace, appModule.id)
            val selectedModules = kotlinModulePlan.orderedModules.associateBy { it.id }
            val moduleIds = kotlinModulePlan.orderedModules.map { it.id }
            val buildOrderDependencies = kotlinModulePlan.orderedModules.flatMap { module ->
                module.dependencies
                    .filter { it.kind == BuildDependencyKind.PROJECT }
                    .map { module.id to it.notation }
            }
            val nativeModuleOrder = NativeCore.planBuildOrder(moduleIds, buildOrderDependencies)
            require(nativeModuleOrder.size == selectedModules.size &&
                nativeModuleOrder.toSet() == selectedModules.keys) {
                "O núcleo C++ devolveu um plano de módulos incompleto ou inválido."
            }
            val appDependencyPlan = kotlinModulePlan.copy(
                orderedModules = nativeModuleOrder.map { selectedModules.getValue(it) },
            )
            val scanned = appDependencyPlan.orderedModules.associate { module ->
                module.id to com.amatchstudio.code.buildengine.QBuildModuleSourceScanner.scan(root, module)
            }
            val appSources = scanned.getValue(appModule.id)
            val offlineLibraries = com.amatchstudio.code.buildengine.OfflineMavenRepository(File(kotlinRoot, BundledKotlin.REPOSITORY))
            val kotlinSources = scanned.values.flatMap { it.kotlin }
            val kotlinRuntime = if (kotlinSources.isEmpty()) emptyList() else KotlinLibraries.runtime(kotlinRoot, kotlinSources)
            val baseManifest = appSources.manifest ?: File(buildDir, "qbuild-base-manifest.xml").apply {
                writeText(generatedManifest(
                    model.packageName, model.name, appMinSdk, target.targetSdk, target.entryPoint, target.id,
                ))
            }
            val resolver = com.amatchstudio.code.buildengine.QBuildDependencyResolver { cache ->
                com.amatchstudio.code.buildengine.MavenDependencyResolver(
                    cache, offline = offlineLibraries,
                )
            }
            val resolved = resolver.resolve(root, appDependencyPlan, File(root, ".qbuild/cache"))
            val appResolved = resolved.firstOrNull { it.moduleId == appModule.id }
            fun compileResourceDirectory(name: String, inputDirectory: File, outputArchive: File): PackagingStepResult {
                val command = listOf(aapt2.absolutePath, "compile", "--dir", inputDirectory.absolutePath, "-o", outputArchive.absolutePath)
                val taskKey = "qbuild-resource-compile:$name:${outputArchive.absolutePath}"
                val taskCache = QBuildCompileCache(File(root, ".amatch/build-cache"))
                val fingerprint = taskCache.fingerprint(
                    listOf("aapt2-resource-v1") + command,
                    listOf(inputDirectory, File(aapt2.absolutePath)),
                )
                if (taskCache.isTaskUpToDate(taskKey, fingerprint, listOf(outputArchive))) {
                    return PackagingStepResult(true, "Recursos sem alterações; arquivo compilado reutilizado.", "UP-TO-DATE")
                }
                outputArchive.delete()
                val startedAt = System.nanoTime()
                val result = process.run(command, root)
                val succeeded = result.succeeded && outputArchive.isFile && outputArchive.length() > 0L
                val log = when {
                    !result.succeeded -> result.stderr.ifBlank { result.stdout }
                    !outputArchive.isFile || outputArchive.length() == 0L -> "AAPT2 não gerou ${outputArchive.name}. ${result.stderr}"
                    else -> result.stderr.ifBlank { result.stdout }
                }
                if (succeeded) taskCache.markTaskSuccessful(taskKey, fingerprint, listOf(outputArchive))
                return PackagingStepResult(succeeded, log, if (succeeded) "RECOMPILED" else "FAILED",
                    (System.nanoTime() - startedAt) / 1_000_000)
            }
            val spec = signing ?: run {
                val debugKeystore = File(packagingRoot, PackagingLayout.DEBUG_KEYSTORE)
                DebugKeystoreProvisioner(debugKeystore.absolutePath).ensureAvailable()
                SigningSpec(
                    debugKeystore,
                    DebugKeystoreDefaults.STORE_PASSWORD,
                    DebugKeystoreDefaults.KEY_ALIAS,
                    DebugKeystoreDefaults.KEY_PASSWORD,
                )
            }
            require(spec.keystore.isFile) { "Keystore não encontrado: ${spec.keystore.name}" }
            val finalApk = File(buildDir, "${target.id}-${variant.label}.apk")
            val compileCache = QBuildCompileCache(File(root, ".amatch/build-cache"))
            // A pasta de um AAR extraído tem o hash dele no nome: basta o nome, sem reler o conteúdo.
            val aarRoots = resolved.flatMap { it.aarDependencies }.map { it.contents.rootDirectory }.distinct()
            val aarPrefixes = aarRoots.map { it.path + File.separator }
            val dependencyInputs = resolved.flatMap { it.compileClasspath + it.runtimeClasspath }.distinct()
                .filter { jar -> aarPrefixes.none { jar.path.startsWith(it) } }
            val toolchainInputs = listOf(
                java, File(javaRoot, "lib/modules"), File(javaRoot, PackagingLayout.JVM_LIBRARY),
                androidJar, d8Jar, signerJar, aapt2,
                File(kotlinRoot, "lib"), File(cppRoot, "usr/bin/clang"),
                NativeSysroot.cppRuntime(cppRoot), spec.keystore,
            )
            val previousCppDependencies = File(buildDir, "qbuild/native").walkTopDown()
                .filter { it.isFile && it.extension == "d" }
                .flatMap { readCppDependencies(it).asSequence() }
                .toList()
            val systemHeaderCandidates = scanned.values.flatMap { sources ->
                (sources.c + sources.cpp).flatMap { source ->
                    cppIncludeCandidates(source, listOf(File(ndk.sysrootPath, "usr/include")))
                }
            }
            stage("A verificar alterações")
            val buildFingerprint = compileCache.fingerprint(
                signature = listOf(
                    "qbuild-android-v2", model.version, model.versionCode.toString(), variant.label, model.packageName, model.name, target.id,
                    target.minSdk.toString(), target.targetSdk.toString(), target.compileSdk.toString(),
                    target.entryPoint.name, appMinSdk.toString(), spec.keyAlias, spec.keystore.absolutePath,
                    ndk.abi,
                ) + aarRoots.map { it.name },
                inputFiles = ProjectBuildInputs.collect(root) + dependencyInputs + toolchainInputs +
                    previousCppDependencies + systemHeaderCandidates,
            )
            val buildCacheKey = "android-apk:${target.id}:${variant.label}:${spec.keystore.absolutePath}:${spec.keyAlias}"
            val buildCacheHit = compileCache.isTaskUpToDate(buildCacheKey, buildFingerprint, listOf(finalApk))
            if (buildCacheHit) {
                val expectsDex = scanned.values.any { it.java.isNotEmpty() || it.kotlin.isNotEmpty() || it.resourcesDirectory != null } ||
                    appResolved?.runtimeClasspath?.isNotEmpty() == true
                val validation = validateArchive(finalApk, model.packageName, target.entryPoint, target.id,
                    scanned.values.any { it.c.isNotEmpty() || it.cpp.isNotEmpty() },
                    expectsDex)
                if (validation == null) {
                    val cached = PipelineStepResult("android-apk:${target.id}", true,
                        "Entradas, toolchain e assinatura sem alterações; APK validado reutilizado.", "FROM-CACHE")
                    onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                        "TASK_STATUS", "[FROM-CACHE] ${cached.stepName} (0 ms): ${cached.log}",
                    ))
                    onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                        "SUCCESS", "APK ${finalApk.name} reutilizado do cache persistente.",
                    ))
                    return BuildOutcome(true, "APK ${variant.title} reutilizado e validado.", listOf(cached), finalApk,
                        System.currentTimeMillis() - started)
                }
                compileCache.invalidateTask(buildCacheKey)
            } else if (compileCache.hasTaskState(buildCacheKey)) {
                onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                    "TASK_STATUS", "[INVALIDATED] android-apk:${target.id} (0 ms): source, dependency, Gradle/AMATCH config, SDK/NDK, toolchain or signing input changed.",
                ))
            }
            stage("A juntar manifesto e recursos")
            qbuildOutput.mkdirs()
            val dependencyManifests = appDependencyPlan.orderedModules
                .filter { it.id != appModule.id && it.type.isAndroid }
                .mapNotNull { scanned[it.id]?.manifest } +
                appResolved?.aarDependencies.orEmpty().mapNotNull { it.contents.manifestFile }
            val mergedManifest = QBuildAndroidPackaging.mergeManifest(
                baseManifest,
                dependencyManifests.distinctBy { it.canonicalPath },
                File(buildDir, "qbuild/AndroidManifest.xml"),
                model.packageName,
            )
            QBuildAndroidPackaging.ensurePackageName(mergedManifest, model.packageName)
            QBuildAndroidPackaging.applySdkVersions(mergedManifest, appMinSdk, target.targetSdk)

            val resourceInputs = mutableListOf<Pair<String, File>>()
            appDependencyPlan.orderedModules.forEach { module ->
                scanned[module.id]?.resourcesDirectory?.let { resourceInputs += module.id to it }
            }
            appResolved?.aarDependencies?.forEachIndexed { index, dependency ->
                dependency.contents.resourcesDirectory?.let {
                    resourceInputs += "aar_${index}" to it
                }
            }
            val compiledResources = File(buildDir, "qbuild/compiled-resources.zip")
            // As bibliotecas contam pelo nome, que já é o hash do conteúdo: assim só se lê o que é do projeto.
            val resourcesKey = "qbuild-resources:${target.id}"
            val resourcesFingerprint = compileCache.fingerprint(
                listOf("qbuild-resources-v1") + resourceInputs.map { (owner, directory) -> "$owner:${directory.path}" },
                resourceInputs.map { it.second }.filter { directory -> aarPrefixes.none { directory.path.startsWith(it) } } + aapt2,
            )
            val compiledResourcesPath = if (compileCache.isTaskUpToDate(resourcesKey, resourcesFingerprint, listOf(compiledResources))) {
                step("qbuild-resources:merged", true, "Recursos sem alterações; arquivo compilado reutilizado.", "UP-TO-DATE")
                compiledResources.absolutePath
            } else {
                QBuildAndroidPackaging.mergeResources(resourceInputs, File(buildDir, "qbuild/merged-res"))?.let { merged ->
                    val result = compileResourceDirectory("merged", merged, compiledResources)
                    step("qbuild-resources:merged", result.succeeded, result.log, result.status, result.durationMs)
                    if (result.succeeded) compileCache.markTaskSuccessful(resourcesKey, resourcesFingerprint, listOf(compiledResources))
                    compiledResources.absolutePath
                }
            }
            val generatedByModule = linkedMapOf<String, MutableList<File>>()
            val probeApk = File(buildDir, "qbuild/resources-probe.apk")

            // Uma só ligação dá os IDs de todos os pacotes: são os mesmos que ficam no APK.
            if (compiledResourcesPath != null) {
                val appNamespace = appModule.namespace ?: model.packageName
                val libraryModules = appDependencyPlan.orderedModules.filter {
                    it.id != appModule.id && it.type == BuildModuleType.ANDROID_LIBRARY && scanned[it.id]?.resourcesDirectory != null
                }
                val namespaces = libraryModules.associate { module ->
                    module.id to (module.namespace ?: error("Módulo Android '${module.id}' sem namespace."))
                }
                val output = File(qbuildOutput, "generated/r/java")
                probeApk.delete()
                val linkResult = com.amatchstudio.code.buildengine.Aapt2LinkExecutor(
                    aaptConfig, process, root, compiledResourcesPath, output.absolutePath, appNamespace,
                    extraPackages = namespaces.values.filter { it != appNamespace }.distinct(),
                ).link(mergedManifest.absolutePath, probeApk.absolutePath)
                step("qbuild-aapt2-generate-r", linkResult.succeeded, linkResult.log, linkResult.status, linkResult.durationMs)
                require(linkResult.succeeded) { "AAPT2 não conseguiu ligar os recursos: ${linkResult.log}" }
                probeApk.delete()
                fun generated(namespace: String) = File(output, namespace.replace('.', '/') + "/R.java")
                generatedByModule.getOrPut(appModule.id) { mutableListOf() } += generated(appNamespace)
                namespaces.filterValues { it != appNamespace }.forEach { (id, namespace) ->
                    generatedByModule.getOrPut(id) { mutableListOf() } += generated(namespace)
                }
                val appR = QBuildResources.parseR(generated(appNamespace))
                val librariesOutput = File(qbuildOutput, "generated/libraries/java").apply { deleteRecursively() }
                appResolved?.aarDependencies.orEmpty().groupBy { dependency ->
                    dependency.contents.manifestFile?.takeIf(File::isFile)?.readText()?.let { MANIFEST_PACKAGE.find(it)?.groupValues?.get(1) }
                }.forEach { (namespace, dependencies) ->
                    if (namespace == null || namespace == appNamespace || namespace in namespaces.values) return@forEach
                    dependencies.firstNotNullOfOrNull { dependency ->
                        QBuildResources.writeLibraryR(appR, namespace, File(dependency.contents.rootDirectory, "R.txt"), librariesOutput)
                    }?.let { generatedByModule.getOrPut(appModule.id) { mutableListOf() } += it }
                }
            }
            val generatedSources = generatedByModule.values.flatten().distinctBy { it.canonicalPath }

            val hasJvm = scanned.values.any { it.java.isNotEmpty() || it.kotlin.isNotEmpty() } ||
                generatedSources.isNotEmpty() || appResolved?.runtimeClasspath?.isNotEmpty() == true
            val hasNative = scanned.values.any { it.c.isNotEmpty() || it.cpp.isNotEmpty() }
            val appHasNative = appSources.c.isNotEmpty() || appSources.cpp.isNotEmpty()
            if (target.entryPoint == EntryPoint.NATIVE_ACTIVITY) {
                require(appHasNative) {
                    "O entry point NativeActivity exige fontes C/C++ no módulo android-app '${appModule.id}'."
                }
            }
            if (hasJvm) {
                require(java.isFile && d8Jar.isFile) {
                    "JDK/D8 ausente. Instale o suporte Java/Kotlin e as ferramentas Android."
                }
            }
            if (scanned.values.any { it.kotlin.isNotEmpty() }) {
                require(File(kotlinRoot, "lib/kotlin-compiler.jar").isFile &&
                    File(kotlinRoot, "lib/kotlin-preloader.jar").isFile) {
                    "Compilador Kotlin incompleto. Reinstale o suporte Kotlin."
                }
            }
            if (hasNative) {
                require(File(ndk.clangPath).isFile &&
                    File(ndk.sysrootPath, "usr/include/android/native_activity.h").isFile) {
                    "As ferramentas C/C++ ainda não estão instaladas. Abra Definições > SDK e compiladores."
                }
            }

            stage("A resolver dependências e compilar módulos")
            val engine = QBuildEngine(process)
            val jvmResult = engine.compileJvmModules(
                root,
                appModule.id,
                QBuildJvmToolchain(
                    java.absolutePath,
                    androidJar.absolutePath,
                    kotlinRoot.absolutePath,
                    kotlinRuntime,
                ),
                qbuildOutput,
                File(root, ".qbuild/cache"),
                generatedByModule.mapValues { it.value.toList() },
                resolved,
                workspace,
            )
            jvmResult.compilation.steps.forEach { result ->
                step(result.stepName, result.succeeded, result.log, result.status, result.durationMs)
            }
            require(jvmResult.compilation.succeeded) { "A compilação Java/Kotlin QBuild falhou." }

            val moduleDependencies = workspace.modules.associate { module ->
                module.id to module.dependencies
                    .filter { it.kind == BuildDependencyKind.PROJECT }
                    .map { it.notation }
            }
            val nativeResult = if (hasNative) {
                stage("A compilar e ligar módulos nativos")
                engine.compileNativeModules(
                    jvmResult.compilation,
                    ndk,
                    File(qbuildOutput, "native"),
                    moduleDependencies,
                )
            } else {
                com.amatchstudio.code.buildengine.QBuildNativeCompilationResult(emptyList(), emptyMap())
            }
            nativeResult.steps.forEach { result -> step(result.stepName, result.succeeded, result.log, result.status, result.durationMs) }
            require(nativeResult.succeeded) { "A compilação C/C++ QBuild falhou." }

            val classFiles = jvmResult.compilation.moduleOutputs.values.flatMap { output ->
                output.classesDirectory.walkTopDown().filter { it.isFile && it.extension == "class" }.toList()
            }
            val runtimeFiles = resolved.firstOrNull { it.moduleId == appModule.id }?.runtimeClasspath.orEmpty()
            val libraryJars = (runtimeFiles + kotlinRuntime.filterNot { jar ->
                runtimeFiles.any { it.name.startsWith(jar.nameWithoutExtension + "-") }
            }).filter { it.isFile && it.extension == "jar" }.distinctBy { it.canonicalPath }
            val d8 = com.amatchstudio.code.buildengine.D8Executor(
                D8Config(java.absolutePath, d8Jar.absolutePath, androidJar.absolutePath, appMinSdk), process, root,
            )
            val dexFiles = mutableListOf<File>()
            if (classFiles.isNotEmpty()) {
                stage("A converter classes para DEX")
                val dexDirectory = File(buildDir, "qbuild/dex")
                val dexResult = d8.dex(classFiles.map { it.absolutePath }, dexDirectory.absolutePath, libraryJars)
                step("qbuild-d8", dexResult.succeeded, dexResult.log, dexResult.status, dexResult.durationMs)
                require(dexResult.succeeded) { "D8 não conseguiu gerar classes.dex." }
                dexFiles += com.amatchstudio.code.buildengine.D8Executor.outputs(dexDirectory)
            }
            val prebuiltDex = libraryJars.associateWith { offlineLibraries.dexFor(it) }
            dexFiles += prebuiltDex.values.filterNotNull()
            val remainingJars = prebuiltDex.filterValues { it == null }.keys.filter { jar ->
                ZipFile(jar).use { zip -> zip.entries().asSequence().any { it.name.endsWith(".class") } }
            }
            if (remainingJars.isNotEmpty()) {
                stage("A preparar bibliotecas")
                // As bibliotecas mudam pouco: o DEX delas serve para todos os projetos que usem as mesmas.
                val key = compileCache.fingerprint(listOf("library-dex-v1", appMinSdk.toString()), remainingJars + d8Jar).take(32)
                val cacheRoot = File(app.cacheDir, "library-dex")
                val directory = File(cacheRoot, key)
                if (!File(directory, "classes.dex").isFile) {
                    val temporary = File(cacheRoot, "$key.tmp")
                    val result = d8.dex(remainingJars.map { it.absolutePath }, temporary.absolutePath, libraryJars - remainingJars.toSet())
                    step("qbuild-d8-libraries", result.succeeded, result.log, result.status, result.durationMs)
                    require(result.succeeded) { "D8 não conseguiu converter as bibliotecas do projeto." }
                    directory.deleteRecursively()
                    check(temporary.renameTo(directory)) { "Não foi possível guardar o DEX das bibliotecas." }
                } else {
                    step("qbuild-d8-libraries", true, "Bibliotecas já convertidas; DEX reutilizado.", "UP-TO-DATE")
                }
                dexFiles += com.amatchstudio.code.buildengine.D8Executor.outputs(directory)
            }

            stage("A empacotar recursos, assets e bibliotecas")
            val unsigned = File(buildDir, "${target.id}-${variant.label}-unsigned.apk")
            unsigned.delete()
            val finalLink = com.amatchstudio.code.buildengine.Aapt2LinkExecutor(
                aaptConfig, process, root, compiledResourcesPath,
            ).link(mergedManifest.absolutePath, unsigned.absolutePath)
            step("qbuild-aapt2-link", finalLink.succeeded, finalLink.log, finalLink.status, finalLink.durationMs)
            require(finalLink.succeeded) { "AAPT2 não conseguiu gerar o APK base." }

            val nativeRuntime = NativeSysroot.cppRuntime(cppRoot)
            val moduleAssets = scanned.mapNotNull { (id, sources) ->
                sources.assetsDirectory?.let { id to it }
            }
            val apkEntries = QBuildAndroidPackaging.collectApkEntries(
                moduleAssets,
                resolved,
                nativeResult,
                nativeRuntime.takeIf { it.isFile },
            ).toMutableMap()
            dexFiles.forEachIndexed { index, file ->
                apkEntries[if (index == 0) "classes.dex" else "classes${index + 1}.dex"] = file.absolutePath
            }
            apkEntries += QBuildResources.collectServices(libraryJars, File(buildDir, "qbuild/services"))
            nativeResult.moduleOutputs[appModule.id]?.sharedLibrary?.let { appLibrary ->
                apkEntries["lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/lib${target.id}.so"] = appLibrary.absolutePath
            }
            if (apkEntries.isNotEmpty()) {
                ApkAssembler.addEntries(unsigned.absolutePath, apkEntries)
                step("qbuild-assemble", true, "Entradas: ${apkEntries.keys.sorted().joinToString()}", "RECOMPILED")
            }

            stage("A assinar e verificar APK")
            val sign = ApkSignerExecutor(
                ApkSignerConfig(
                    java.absolutePath, signerJar.absolutePath, spec.keystore.absolutePath,
                    spec.storePassword, spec.keyAlias, spec.keyPassword,
                    minSdkVersion = appMinSdk,
                ), process, root,
            ).sign(unsigned.absolutePath)
            step("qbuild-sign", sign.succeeded, sign.log, sign.status, sign.durationMs)
            require(sign.succeeded) { "A assinatura do APK QBuild falhou." }

            val temporaryFinalApk = File(buildDir, finalApk.name + ".tmp")
            check(unsigned.renameTo(temporaryFinalApk) || runCatching {
                unsigned.copyTo(temporaryFinalApk, true); unsigned.delete(); true
            }.getOrDefault(false)) { "Não foi possível preparar o APK final." }
            val validation = validateArchive(temporaryFinalApk, model.packageName, target.entryPoint, target.id, appHasNative, dexFiles.isNotEmpty())
            if (validation != null) {
                temporaryFinalApk.delete()
                throw BuildEngineException(validation)
            }
            try {
                Files.move(temporaryFinalApk.toPath(), finalApk.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                temporaryFinalApk.copyTo(finalApk, overwrite = true)
                temporaryFinalApk.delete()
            }
            step("qbuild-verify-package", true, "PackageManager reconheceu o manifesto e as entradas do APK.", "UP-TO-DATE")
            compileCache.markTaskSuccessful(buildCacheKey, buildFingerprint, listOf(finalApk))
            onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                "SUCCESS", "APK QBuild ${finalApk.name} gerado, assinado e validado.",
            ))
            BuildOutcome(true, "APK ${variant.title} QBuild gerado e validado.", steps, finalApk, System.currentTimeMillis() - started)
        } catch (error: Exception) {
            val message = error.message ?: "Falha ao compilar o workspace QBuild."
            BuildOutcome(false, message, steps, null, System.currentTimeMillis() - started)
        }
    }

    private companion object {
        val MANIFEST_PACKAGE = Regex("""<manifest[^>]*\bpackage\s*=\s*["']([^"']+)["']""")
    }

    private fun generatedManifest(
        packageName: String,
        appName: String,
        minSdk: Int,
        targetSdk: Int,
        entryPoint: EntryPoint,
        targetId: String,
    ): String {
        require(packageName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))) {
            "Pacote inválido: $packageName"
        }
        val escapedName = appName.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
        val native = entryPoint == EntryPoint.NATIVE_ACTIVITY
        val activity = if (native) "android.app.NativeActivity" else ".MainActivity"
        val nativeMeta = if (native) "<meta-data android:name=\"android.app.lib_name\" android:value=\"$targetId\"/>" else ""
        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$packageName">
    <uses-sdk android:minSdkVersion="$minSdk" android:targetSdkVersion="$targetSdk" />
    <application android:label="$escapedName" android:icon="@mipmap/ic_launcher" android:roundIcon="@mipmap/ic_launcher" android:hasCode="${!native}" android:extractNativeLibs="true" android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity android:name="$activity" android:exported="true">
            <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
            $nativeMeta
        </activity>
    </application>
</manifest>
"""
    }

    private fun validateArchive(
        apk: File,
        expectedPackage: String,
        entryPoint: EntryPoint,
        targetId: String,
        hasNative: Boolean,
        hasDex: Boolean,
    ): String? {
        if (!apk.isFile || apk.length() == 0L) return "APK QBuild final ausente ou vazio."
        try {
            ZipFile(apk).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") == null) return "APK sem AndroidManifest.xml."
                if (hasDex && zip.getEntry("classes.dex") == null) return "APK sem classes.dex."
                if (hasNative && zip.getEntry("lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/lib$targetId.so") == null) {
                    return "APK sem lib$targetId.so em ${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}."
                }
            }
        } catch (error: Exception) {
            return "APK QBuild inválido: ${error.message}"
        }
        val flags = PackageManager.GET_ACTIVITIES
        val info = try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                app.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            }
        } catch (error: Exception) {
            return "PackageManager não conseguiu analisar o APK: ${error.message}"
        } ?: return "PackageManager rejeitou o manifesto compilado."
        if (info.packageName != expectedPackage) return "Pacote interno '${info.packageName}' não corresponde a '$expectedPackage'."
        val expectedActivity = if (entryPoint == EntryPoint.NATIVE_ACTIVITY) {
            "android.app.NativeActivity"
        } else "$expectedPackage.MainActivity"
        if (info.activities.orEmpty().none { it.name == expectedActivity && it.exported }) {
            return "Activity de entrada '$expectedActivity' não está exportada."
        }
        return null
    }
}
