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
        fun stage(message: String) {
            onStage(message)
            onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("STAGE", message))
        }

        return try {
            val root = projectDir.canonicalFile
            val model = ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(root))
            val target = model.targets.firstOrNull() ?: error("O projeto precisa de pelo menos um target.")
            require(target.minSdk in AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK) {
                "minSdk deve estar entre API ${AndroidSdkLevels.MIN_API} e ${AndroidSdkLevels.COMPILE_SDK}."
            }
            require(target.compileSdk == AndroidSdkLevels.COMPILE_SDK) {
                "compileSdk disponível neste ambiente: API ${AndroidSdkLevels.COMPILE_SDK}."
            }
            require(target.targetSdk in target.minSdk..target.compileSdk) {
                "targetSdk deve estar entre minSdk e compileSdk."
            }
            if (variant == BuildVariant.RELEASE) requireNotNull(signing) {
                "Para o build Release escolha uma chave de assinatura."
            }

            stage("A ler workspace QBuild")
            val workspace = BuildWorkspaceLoader.loadFromFile(BuildWorkspaceLoader.fileFor(root))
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
            val javaRoot = File(toolchain, ToolchainLayout.subdirFor(Language.JAVA))
            val cppRoot = File(toolchain, ToolchainLayout.subdirFor(Language.CPP))
            val kotlinRoot = File(toolchain, ToolchainLayout.subdirFor(Language.KOTLIN))
            val packagingRoot = File(toolchain, PackagingLayout.SUBDIR)
            val java = File(javaRoot, PackagingLayout.JAVA_BINARY)
            val androidJar = File(packagingRoot, PackagingLayout.ANDROID_JAR)
            val d8Jar = File(packagingRoot, PackagingLayout.D8_JAR)
            val signerJar = File(packagingRoot, PackagingLayout.APKSIGNER_JAR)
            val aapt2 = File(packagingRoot, PackagingLayout.AAPT2_BINARY)
            require(aapt2.isFile) { "As ferramentas Android ainda não estão instaladas. Abra Definições > SDK e Toolchains." }
            require(androidJar.isFile) { "android.jar ausente. Reinstale a plataforma Android em Configurações." }

            val kotlinLibs = File(kotlinRoot, "compose-libs").listFiles()
                ?.filter { it.isFile && it.extension.equals("jar", true) }.orEmpty()
            val kotlinPlugin = kotlinLibs.firstOrNull { it.name.startsWith("kotlin-compose-compiler-plugin") }
            val kotlinRuntime = kotlinLibs.filterNot { it == kotlinPlugin }
            val qbuildOutput = File(root, "build/qbuild")
            val buildDir = File(root, "build")
            buildDir.mkdirs()
            val process = RealProcessRunner(com.amatchstudio.code.buildengine.ProcessOutputListener(onOutput))
            val aaptConfig = Aapt2Config(aapt2.absolutePath, androidJar.absolutePath)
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
            val baseManifest = appSources.manifest ?: File(buildDir, "qbuild-base-manifest.xml").apply {
                writeText(generatedManifest(
                    model.packageName, model.name, appMinSdk, target.targetSdk, target.entryPoint, target.id,
                ))
            }
            val resolver = com.amatchstudio.code.buildengine.QBuildDependencyResolver()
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
            val dependencyInputs = resolved.flatMap { module ->
                module.compileClasspath + module.runtimeClasspath + module.aarDependencies.flatMap { dependency ->
                    listOfNotNull(dependency.contents.rootDirectory, dependency.contents.manifestFile,
                        dependency.contents.resourcesDirectory, dependency.contents.assetsDirectory) + dependency.contents.classJars
                }
            }
            val toolchainInputs = listOf(
                java, File(javaRoot, "lib/modules"), File(javaRoot, PackagingLayout.JVM_LIBRARY),
                androidJar, d8Jar, signerJar, aapt2,
                File(kotlinRoot, "lib"), File(kotlinRoot, "compose-libs"), File(cppRoot, "usr/bin/clang"),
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
            val buildFingerprint = compileCache.fingerprint(
                signature = listOf(
                    "qbuild-android-v1", variant.label, model.packageName, model.name, target.id,
                    target.minSdk.toString(), target.targetSdk.toString(), target.compileSdk.toString(),
                    target.entryPoint.name, appMinSdk.toString(), spec.keyAlias, spec.keystore.absolutePath,
                    ndk.abi,
                ),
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
            val mergedResources = QBuildAndroidPackaging.mergeResources(
                resourceInputs,
                File(buildDir, "qbuild/merged-res"),
            )
            val compiledResources = File(buildDir, "qbuild/compiled-resources.zip")
            val compiledResourcesPath = if (mergedResources != null) {
                val result = compileResourceDirectory("merged", mergedResources, compiledResources)
                step("qbuild-resources:merged", result.succeeded, result.log, result.status, result.durationMs)
                compiledResources.absolutePath
            } else null
            val generatedByModule = linkedMapOf<String, MutableList<File>>()
            val probeApk = File(buildDir, "qbuild/resources-probe.apk")

            fun generateR(namespace: String, resources: List<Pair<String, File>>, moduleId: String): List<File> {
                val merged = QBuildAndroidPackaging.mergeResources(
                    resources,
                    File(buildDir, "qbuild/r-res/${moduleId.replace(Regex("[^A-Za-z0-9_-]"), "_")}"),
                ) ?: return emptyList()
                val compiled = File(buildDir, "qbuild/r-res/${moduleId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.zip")
                val compileResult = compileResourceDirectory(moduleId, merged, compiled)
                step("qbuild-resources:$moduleId", compileResult.succeeded, compileResult.log,
                    compileResult.status, compileResult.durationMs)
                val output = File(qbuildOutput, "generated/${moduleId.replace(Regex("[^A-Za-z0-9_-]"), "_")}/java")
                probeApk.delete()
                val linkResult = com.amatchstudio.code.buildengine.Aapt2LinkExecutor(
                    aaptConfig, process, root, compiled.absolutePath, output.absolutePath, namespace,
                ).link(mergedManifest.absolutePath, probeApk.absolutePath)
                step("qbuild-aapt2-generate-r:$moduleId", linkResult.succeeded, linkResult.log, linkResult.status, linkResult.durationMs)
                probeApk.delete()
                return output.walkTopDown().filter { it.isFile && it.extension == "java" }.toList()
            }

            // The application R class sees the merged resources from project modules and AARs.
            if (mergedResources != null) {
                generatedByModule.getOrPut(appModule.id) { mutableListOf() } += generateR(
                    appModule.namespace ?: model.packageName,
                    resourceInputs,
                    appModule.id,
                )
            }
            // Android library modules receive R classes in their own namespaces.
            appDependencyPlan.orderedModules.filter {
                it.id != appModule.id && it.type == BuildModuleType.ANDROID_LIBRARY
            }.forEach { module ->
                val moduleResources = scanned[module.id]?.resourcesDirectory
                    ?.let { listOf(module.id to it) }.orEmpty()
                if (moduleResources.isNotEmpty()) {
                    generatedByModule.getOrPut(module.id) { mutableListOf() } += generateR(
                        module.namespace ?: error("Módulo Android '${module.id}' sem namespace."),
                        moduleResources,
                        module.id,
                    )
                }
            }
            // AARs with a declared manifest package also receive their own generated R class.
            appResolved?.aarDependencies?.forEachIndexed { index, dependency ->
                val aarResources = dependency.contents.resourcesDirectory
                    ?.let { listOf("aar_$index" to it) }.orEmpty()
                val manifestText = dependency.contents.manifestFile?.takeIf { it.isFile }?.readText().orEmpty()
                val aarNamespace = Regex("""<manifest[^>]*\bpackage\s*=\s*["']([^"']+)["']""")
                    .find(manifestText)?.groupValues?.getOrNull(1)
                if (aarResources.isNotEmpty() && !aarNamespace.isNullOrBlank()) {
                    generatedByModule.getOrPut(appModule.id) { mutableListOf() } += generateR(
                        aarNamespace, aarResources, "aar_$index",
                    )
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
                    "As ferramentas C/C++ ainda não estão instaladas. Abra Definições > SDK e Toolchains."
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
                    kotlinPlugin?.absolutePath,
                    kotlinRuntime,
                ),
                qbuildOutput,
                File(root, ".qbuild/cache"),
                generatedByModule.mapValues { it.value.toList() },
                resolved,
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
            val kotlinRuntimeInputs = if (scanned.values.any { it.kotlin.isNotEmpty() }) kotlinRuntime else emptyList()
            val dexInputs = (classFiles + runtimeFiles + kotlinRuntimeInputs).distinctBy { it.canonicalPath }
            val dexDirectory = File(buildDir, "qbuild/dex")
            var dexPath: File? = null
            if (dexInputs.isNotEmpty()) {
                stage("A converter classes para DEX")
                val dexResult = com.amatchstudio.code.buildengine.D8Executor(
                    D8Config(
                        java.absolutePath, d8Jar.absolutePath, androidJar.absolutePath, appMinSdk,
                    ), process, root,
                ).dex(dexInputs.map { it.absolutePath }, dexDirectory.absolutePath)
                step("qbuild-d8", dexResult.succeeded, dexResult.log, dexResult.status, dexResult.durationMs)
                require(dexResult.succeeded) { "D8 não conseguiu gerar classes.dex." }
                dexPath = File(dexDirectory, "classes.dex")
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
            if (dexPath != null) apkEntries["classes.dex"] = dexPath.absolutePath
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
            val validation = validateArchive(temporaryFinalApk, model.packageName, target.entryPoint, target.id, appHasNative, dexPath != null)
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
            onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("ERROR", message))
            BuildOutcome(false, message, steps, null, System.currentTimeMillis() - started)
        }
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
