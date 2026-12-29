package com.amatchstudio.code.ide

import android.app.Application
import com.amatchstudio.code.buildengine.Aapt2Config
import com.amatchstudio.code.buildengine.Aapt2LinkExecutor
import com.amatchstudio.code.buildengine.ApkSignerConfig
import com.amatchstudio.code.buildengine.ApkSignerExecutor
import com.amatchstudio.code.buildengine.BuildPipeline
import com.amatchstudio.code.buildengine.CompositeTaskExecutor
import com.amatchstudio.code.buildengine.CppLinkExecutor
import com.amatchstudio.code.buildengine.CppTaskExecutor
import com.amatchstudio.code.buildengine.D8Config
import com.amatchstudio.code.buildengine.D8Executor
import com.amatchstudio.code.buildengine.DebugKeystoreDefaults
import com.amatchstudio.code.buildengine.DebugKeystoreProvisioner
import com.amatchstudio.code.buildengine.Dexer
import com.amatchstudio.code.buildengine.JavaCompileCommandBuilder
import com.amatchstudio.code.buildengine.JavaTaskExecutor
import com.amatchstudio.code.buildengine.JavaToolchainConfig
import com.amatchstudio.code.buildengine.KotlinCompileCommandBuilder
import com.amatchstudio.code.buildengine.KotlinTaskExecutor
import com.amatchstudio.code.buildengine.BundledKotlin
import com.amatchstudio.code.buildengine.KotlinLibraries
import com.amatchstudio.code.buildengine.OfflineMavenRepository
import com.amatchstudio.code.buildengine.KotlinToolchainConfig
import com.amatchstudio.code.buildengine.MissingToolchainExecutor
import com.amatchstudio.code.buildengine.NativeSysroot
import com.amatchstudio.code.buildengine.NdkConfig
import com.amatchstudio.code.buildengine.PackagingLayout
import com.amatchstudio.code.buildengine.PackagingStepResult
import com.amatchstudio.code.buildengine.PipelineStepResult
import com.amatchstudio.code.buildengine.ProjectBuildInputs
import com.amatchstudio.code.buildengine.QBuildCompileCache
import com.amatchstudio.code.buildengine.AppBundle
import com.amatchstudio.code.buildengine.KeystoreCrypto
import com.amatchstudio.code.buildengine.RealProcessRunner
import com.amatchstudio.code.buildengine.ToolchainLayout
import com.amatchstudio.code.buildengine.readCppDependencies
import com.amatchstudio.code.buildengine.cppIncludeCandidates
import com.amatchstudio.code.core.NativeCore
import com.amatchstudio.code.projectmodel.AndroidSdkLevels
import com.amatchstudio.code.projectmodel.EntryPoint
import com.amatchstudio.code.projectmodel.Language
import com.amatchstudio.code.projectmodel.ProjectModelLoader
import com.amatchstudio.code.projectmodel.ProjectTemplates
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

enum class BuildVariant(val label: String, val title: String) {
    DEBUG("debug", "Debug"),
    RELEASE("release", "Release"),
}

data class SigningSpec(
    val keystore: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
)

data class BuildOutcome(
    val succeeded: Boolean,
    val summary: String,
    val steps: List<PipelineStepResult>,
    val apk: File?,
    val durationMs: Long,
    /** O Android App Bundle, quando foi pedido. */
    val bundle: File? = null,
) {
    /** O ficheiro que a pessoa pediu. */
    val output: File? get() = bundle ?: apk

    val fullLog: String
        get() = steps.joinToString("\n\n") { "[${it.status}] ${it.stepName} (${it.durationMs} ms)\n${it.log}".trimEnd() }
}

/** Compila projetos no aparelho usando Clang, JDK, Kotlin CLI, D8 e AAPT2. */
class ProjectBuilder(private val app: Application) {

    fun build(
        projectDir: File,
        variant: BuildVariant,
        signing: SigningSpec?,
        onOutput: (com.amatchstudio.code.buildengine.ProcessOutputEvent) -> Unit = {},
        onStage: (String) -> Unit = {},
        bundle: Boolean = false,
    ): BuildOutcome {
        val started = System.currentTimeMillis()
        return try {
            val outcome = execute(projectDir, variant, signing, onOutput, onStage, started)
            if (!bundle || !outcome.succeeded || outcome.apk == null) outcome
            else {
                onStage("A criar o Android App Bundle")
                bundle(outcome, checkNotNull(signing) { "Um AAB precisa de uma chave de assinatura." }, onOutput, started)
            }
        } catch (e: Exception) {
            val message = e.message ?: "Falha ao compilar o projeto."
            onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("ERROR", message))
            BuildOutcome(false, message, emptyList(), null, System.currentTimeMillis() - started)
        }
    }

    private fun bundle(
        outcome: BuildOutcome,
        signing: SigningSpec,
        onOutput: (com.amatchstudio.code.buildengine.ProcessOutputEvent) -> Unit,
        started: Long,
    ): BuildOutcome {
        fun say(channel: String, message: String) = onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(channel, message))
        val apk = checkNotNull(outcome.apk)
        val destination = File(apk.parentFile, apk.nameWithoutExtension + ".aab")
        val proto = File(apk.parentFile, apk.nameWithoutExtension + ".proto.apk")
        val unsigned = File(apk.parentFile, apk.nameWithoutExtension + ".unsigned.aab")
        try {
            // Um bundle antigo não pode passar por novo se este falhar.
            destination.delete()
            val aapt2 = File(app.filesDir, "toolchain/${PackagingLayout.SUBDIR}/${PackagingLayout.AAPT2_BINARY}")
            val converted = RealProcessRunner().run(AppBundle.convertCommand(aapt2.absolutePath, apk, proto), apk.parentFile)
            check(converted.exitCode == 0 && proto.isFile) { "O aapt2 não converteu os recursos: ${(converted.stderr + converted.stdout).trim().take(600)}" }
            val abis = AppBundle.assemble(apk, proto, unsigned)
            val signed = AppBundle.sign(unsigned, ApkSignerConfig("", "", signing.keystore.absolutePath, signing.storePassword, signing.keyAlias, signing.keyPassword))
            check(signed.succeeded) { signed.log }
            Files.move(unsigned.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            say("TASK_STATUS", "[EXECUTED] android-bundle: ${signed.log}")
            if (abis.included.isNotEmpty()) say("INFO", "Processadores: ${abis.included.sorted().joinToString()}.")
            if (abis.left.isNotEmpty()) say("WARNING", "Ficaram de fora ${abis.left.sorted().joinToString()}: o código C++ do projeto só foi compilado para este aparelho.")
            if ("armeabi-v7a" in abis.included && "arm64-v8a" !in abis.included) say("WARNING", "A Google Play não aceita um AAB só com 32 bits. Compila num telemóvel de 64 bits.")
            KeystoreCrypto.inspect(signing.keystore.toPath(), signing.storePassword, signing.keyAlias, signing.keyPassword)
                ?.takeIf { it.validUntil < KeystoreCrypto.PLAY_MINIMUM_EXPIRY }
                ?.let { say("WARNING", "A Google Play não aceita esta chave: a validade tem de passar de 22 de outubro de 2033.") }
            say("SUCCESS", "AAB ${destination.name} criado, assinado e verificado.")
            val step = PipelineStepResult("android-bundle", true, signed.log, "EXECUTED", signed.durationMs)
            return outcome.copy(summary = "AAB assinado gerado.", steps = outcome.steps + step, bundle = destination, durationMs = System.currentTimeMillis() - started)
        } finally {
            proto.delete()
            unsigned.delete()
        }
    }

    private fun execute(
        projectDir: File,
        variant: BuildVariant,
        signing: SigningSpec?,
        onOutput: (com.amatchstudio.code.buildengine.ProcessOutputEvent) -> Unit,
        onStage: (String) -> Unit,
        started: Long,
    ): BuildOutcome {
        onStage("Lendo o projeto")
        onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("INFO", "A compilar ${projectDir.name} (${variant.title})."))
        check(ProjectModelLoader.fileFor(projectDir).isFile) {
            "Este projeto não foi criado na AMATCH Studio Code e não tem o ficheiro ${ProjectModelLoader.fileFor(projectDir).name}, que diz ao compilador o que construir. " +
                "Podes editá-lo, usar o Git e os agentes; para o compilar, usa o Gradle no terminal ou no GitHub Actions."
        }
        val model = ProjectModelLoader.loadFromFile(ProjectModelLoader.fileFor(projectDir))
        NativeProjectValidator.validate(model)
        val declared = model.targets.firstOrNull() ?: error("O projeto precisa ter pelo menos um target.")
        check(declared.id.matches(Regex("[A-Za-z0-9_-]+"))) { "ID de target inválido: ${declared.id}" }
        check(declared.minSdk in AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK) {
            "minSdk deve estar entre API ${AndroidSdkLevels.MIN_API} e ${AndroidSdkLevels.COMPILE_SDK}."
        }
        check(declared.compileSdk <= AndroidSdkLevels.COMPILE_SDK) {
            "A plataforma incluída é a API ${AndroidSdkLevels.COMPILE_SDK}; o projeto pede a ${declared.compileSdk}."
        }
        check(declared.targetSdk in declared.minSdk..declared.compileSdk) {
            "targetSdk deve estar entre minSdk e compileSdk."
        }
        if (variant == BuildVariant.RELEASE) {
            checkNotNull(signing) { "Para o build Release escolha uma chave de assinatura (Definições > Chaves de assinatura)." }
        }

        if (com.amatchstudio.code.projectmodel.BuildWorkspaceLoader.fileFor(projectDir).isFile ||
            ProjectLibraries.requiredBy(projectDir).isNotEmpty()
        ) {
            onStage("A resolver módulos e bibliotecas")
            return QBuildProjectBuilder(app).build(
                projectDir, variant, signing, onOutput, onStage, started,
            )
        }

        fun expand(patterns: List<String>): List<String> = patterns.flatMap { pattern ->
            if ('*' !in pattern && '?' !in pattern && '{' !in pattern) {
                listOf(pattern)
            } else {
                val fs = projectDir.toPath().fileSystem
                val matcher = fs.getPathMatcher("glob:$pattern")
                projectDir.walkTopDown()
                    .onEnter { it == projectDir || it.name != "build" }
                    .filter { it.isFile }
                    .map { it.relativeTo(projectDir).path.replace(File.separatorChar, '/') }
                    .filter { matcher.matches(fs.getPath(it)) }
                    .toList()
            }
        }.distinct().sorted()

        val sources = declared.sources.withUsualFolders(declared.entryPoint)
        val target = declared.copy(
            sources = sources.copy(
                c = expand(sources.c),
                cpp = expand(sources.cpp),
                java = expand(sources.java),
                kotlin = expand(sources.kotlin),
            ),
        )
        val all = target.sources.c + target.sources.cpp + target.sources.java + target.sources.kotlin
        check(all.isNotEmpty()) { "Nenhuma fonte encontrada. Confira os padrões em amatch.project.yaml." }
        val canonicalProject = projectDir.canonicalFile
        all.forEach { relative ->
            val source = File(projectDir, relative).canonicalFile
            check(source.toPath().startsWith(canonicalProject.toPath())) { "Fonte fora da pasta do projeto: $relative" }
            check(source.isFile) { "Arquivo fonte não encontrado: $relative" }
        }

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
        val usesNative = target.sources.c.isNotEmpty() || target.sources.cpp.isNotEmpty()
        val usesJava = target.sources.java.isNotEmpty()
        val usesKotlin = target.sources.kotlin.isNotEmpty()
        val usesJvm = usesJava || usesKotlin

        // Android packaging tools are shared. Java/Kotlin compilers and D8 are conditional:
        // a NativeActivity made only from C/C++ must not need a JDK or a DEX toolchain.
        check(aapt2.isFile) { "AAPT2 ausente. Reinstale as ferramentas Android em Definições." }
        check(androidJar.isFile) { "android.jar ausente. Reinstale a plataforma Android em Definições." }
        if (usesJvm) {
            check(java.isFile) { "Runtime Java ausente. Instale o suporte Java/Kotlin em Definições." }
            check(d8Jar.isFile) { "D8 ausente. Instale as ferramentas Android de DEX em Definições." }
        }
        val clang = File(cppRoot, "usr/bin/clang")
        val sysroot = NativeSysroot.resolve(cppRoot)
        if (usesNative) {
            check(clang.isFile && File(sysroot, "usr/include/android/native_activity.h").isFile) {
                "As ferramentas C/C++ ainda não estão instaladas. Abra Definições > SDK e compiladores."
            }
        }

        val kotlinCompilerJar = File(kotlinRoot, "lib/kotlin-compiler.jar")
        val kotlinPreloaderJar = File(kotlinRoot, "lib/kotlin-preloader.jar")
        if (usesJava || usesKotlin) {
            check(
                File(javaRoot, PackagingLayout.JAVAC_BINARY).isFile &&
                    File(javaRoot, PackagingLayout.JVM_LIBRARY).isFile
            ) { "OpenJDK Android 25 incompleto. Reinstale o ambiente Java em Definições." }
        }

        if (usesKotlin) {
            check(kotlinCompilerJar.isFile && kotlinPreloaderJar.isFile) {
                "O compilador Kotlin está incompleto. Reinstale o suporte Kotlin em Definições."
            }
        }

        // Older projects and imported source trees also receive a default icon without overwriting user artwork.
        ProjectTemplates.ensureDefaultLauncherIcons(projectDir)
        val buildDir = File(projectDir, "build")
        buildDir.mkdirs()
        val spec = if (variant == BuildVariant.RELEASE) {
            signing!!
        } else {
            val debugKeystore = File(packagingRoot, PackagingLayout.DEBUG_KEYSTORE)
            DebugKeystoreProvisioner(debugKeystore.absolutePath).ensureAvailable()
            SigningSpec(debugKeystore, DebugKeystoreDefaults.STORE_PASSWORD, DebugKeystoreDefaults.KEY_ALIAS, DebugKeystoreDefaults.KEY_PASSWORD)
        }
        check(spec.keystore.isFile) { "Keystore não encontrado: ${spec.keystore.name}" }
        val finalApk = File(buildDir, "${target.id}-${variant.label}.apk")
        val compileCache = QBuildCompileCache(File(projectDir, ".amatch/build-cache"))
        val previousCppDependencies = buildDir.walkTopDown().filter { it.isFile && it.extension == "d" }
            .flatMap { readCppDependencies(it).asSequence() }.toList()
        val systemHeaderCandidates = (target.sources.c + target.sources.cpp)
            .map { File(projectDir, it).canonicalFile }
            .flatMap { source -> cppIncludeCandidates(source, listOf(File(sysroot, "usr/include"))) }
        val toolchainInputs = listOf(
            java, File(javaRoot, "lib/modules"), File(javaRoot, PackagingLayout.JVM_LIBRARY),
            androidJar, d8Jar, signerJar, aapt2,
            File(kotlinRoot, "lib"), File(cppRoot, "usr/bin/clang"),
            NativeSysroot.cppRuntime(cppRoot), spec.keystore,
        )
        val buildFingerprint = compileCache.fingerprint(
            signature = listOf(
                "legacy-android-v2", model.version, model.versionCode.toString(), variant.label, model.packageName, model.name, target.id,
                target.minSdk.toString(), target.targetSdk.toString(), target.compileSdk.toString(),
                target.entryPoint.name, spec.keyAlias, spec.keystore.absolutePath,
                com.amatchstudio.code.buildengine.DeviceAbi.current.abi, target.minSdk.toString(),
            ),
            inputFiles = ProjectBuildInputs.collect(projectDir) + toolchainInputs + previousCppDependencies + systemHeaderCandidates,
        )
        val buildCacheKey = "android-apk:${target.id}:${variant.label}:${spec.keystore.absolutePath}:${spec.keyAlias}"
        val buildCacheHit = compileCache.isTaskUpToDate(buildCacheKey, buildFingerprint, listOf(finalApk))
        if (buildCacheHit) {
            val archiveCheck = validateAndroidArchive(finalApk, model.packageName, target.entryPoint, target.id, usesNative, usesJvm)
            if (archiveCheck == null) {
                val cached = PipelineStepResult("android-apk:${target.id}", true,
                    "Entradas e toolchain sem alterações; APK validado reutilizado.", "FROM-CACHE")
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
        val manifest = File(buildDir, "AndroidManifest.xml")
        val resourceDir = File(projectDir, "res")
        val compiledResources = File(buildDir, "compiled-resources.zip")
        val compiledResourcesPath = if (resourceDir.isDirectory && (resourceDir.listFiles()?.isNotEmpty() == true)) {
            val resourceCommand = listOf(aapt2.absolutePath, "compile", "--dir", resourceDir.absolutePath, "-o", compiledResources.absolutePath)
            val resourceTaskKey = "legacy-aapt2-resources:${target.id}:${variant.label}"
            val resourceFingerprint = compileCache.fingerprint(
                listOf("aapt2-resource-v1") + resourceCommand,
                listOf(resourceDir, aapt2),
            )
            val resourceCacheHit = compileCache.isTaskUpToDate(resourceTaskKey, resourceFingerprint, listOf(compiledResources))
            val compileResources = if (resourceCacheHit) {
                com.amatchstudio.code.buildengine.ProcessResult(0, "Recursos reutilizados do cache.", "")
            } else {
                onStage("Compilando recursos Android")
                compiledResources.delete()
                val startedAt = System.nanoTime()
                processRunnerForResources(aapt2, resourceDir, compiledResources, projectDir).also { result ->
                    if (result.succeeded && compiledResources.isFile) {
                        compileCache.markTaskSuccessful(resourceTaskKey, resourceFingerprint, listOf(compiledResources))
                    }
                    onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                        "TASK_STATUS",
                        "[${if (result.succeeded) "RECOMPILED" else "FAILED"}] aapt2-resources (${(System.nanoTime() - startedAt) / 1_000_000} ms): ${result.stderr.ifBlank { result.stdout }}",
                    ))
                }
            }
            if (resourceCacheHit) {
                onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent(
                    "TASK_STATUS", "[UP-TO-DATE] aapt2-resources: recursos reutilizados do cache persistente.",
                ))
            }
            check(compileResources.succeeded) {
                "Falha ao compilar recursos Android (AAPT2): ${compileResources.stderr.ifBlank { compileResources.stdout }}"
            }
            compiledResources.absolutePath
        } else null
        manifest.writeText(androidManifest(model.packageName, model.name, target.minSdk, target.targetSdk, target.entryPoint, target.id))
        val unsigned = File(buildDir, "${target.id}-${variant.label}-unsigned.apk")
        unsigned.delete()

        onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("INFO", "Ferramentas verificadas."))
        val process = RealProcessRunner(
            com.amatchstudio.code.buildengine.ProcessOutputListener(onOutput),
        )
        val kotlinSources = target.sources.kotlin.map { File(projectDir, it) }
        val runtimeJars = if (usesKotlin) KotlinLibraries.runtime(kotlinRoot, kotlinSources).map { it.absolutePath } else emptyList()
        // Juntar DEX já convertido é muito mais rápido do que converter outra vez a biblioteca Kotlin.
        val offlineLibraries = OfflineMavenRepository(File(kotlinRoot, BundledKotlin.REPOSITORY))
        val runtimeInputs = runtimeJars.map { (offlineLibraries.dexFor(File(it)) ?: File(it)).absolutePath }
        val androidClasspath = listOf(androidJar.absolutePath) + runtimeJars
        val classesDir = File(buildDir, "intermediates/${target.id}/classes")
        val javaClassesDir = File(classesDir, "java")
        val kotlinClassesDir = File(classesDir, "kotlin")
        // O Kotlin avisa de cada pasta que recebe e não existe.
        javaClassesDir.mkdirs()
        kotlinClassesDir.mkdirs()
        val ndk = NdkConfig(clang.absolutePath, sysroot.absolutePath, apiLevel = target.minSdk)
        val javaConfig = JavaToolchainConfig(
            javaPath = java.absolutePath,
            androidJarPath = androidJar.absolutePath,
            classOutputDir = javaClassesDir.absolutePath,
            projectSources = target.sources.java,
            classpathJars = runtimeJars + kotlinClassesDir.absolutePath,
        )
        val kotlinConfig = KotlinToolchainConfig(
            javaPath = java.absolutePath,
            kotlinHome = kotlinRoot.absolutePath,
            classpathJars = androidClasspath + javaClassesDir.absolutePath,
            compilerPlugins = KotlinLibraries.compilerPlugins(kotlinRoot, kotlinSources).map { it.absolutePath },
            classOutputDir = kotlinClassesDir.absolutePath,
            projectSources = target.sources.kotlin,
            javaSourceStubs = target.sources.java,
        )

        // Probes reais: a presenca do ficheiro nao prova que o runtime/modulo do compilador arranca.
        if (target.sources.java.isNotEmpty()) {
            val probe = process.run(JavaCompileCommandBuilder.versionCommand(java.absolutePath), projectDir)
            check(probe.succeeded) {
                "O compilador Java do JDK não iniciou (módulo jdk.compiler). ${probe.stderr.ifBlank { probe.stdout }}"
            }
        }
        if (target.sources.kotlin.isNotEmpty()) {
            val probe = process.run(KotlinCompileCommandBuilder.versionCommand(kotlinConfig), projectDir)
            check(probe.succeeded) {
                "O compilador Kotlin não iniciou pelo runtime Java. Verifique os ficheiros lib/kotlin-*.jar. ${probe.stderr.ifBlank { probe.stdout }}"
            }
        }

        val executor = CompositeTaskExecutor(
            cppExecutor = CppTaskExecutor(ndk, process, projectDir),
            javaExecutor = if (usesJava) JavaTaskExecutor(javaConfig, process, projectDir)
                else MissingToolchainExecutor("Este target não declara fontes Java."),
            kotlinExecutor = if (usesKotlin) KotlinTaskExecutor(kotlinConfig, process, projectDir)
                else MissingToolchainExecutor("Este target não declara fontes Kotlin."),
        )
        val dexer = object : Dexer {
            override fun dex(classFilePaths: List<String>, outputDir: String): PackagingStepResult {
                val classes = classesDir.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.absolutePath }.toList()
                return D8Executor(
                    D8Config(
                        javaPath = java.absolutePath,
                        d8JarPath = d8Jar.absolutePath,
                        androidJarPath = androidJar.absolutePath,
                        minApi = target.minSdk,
                    ),
                    process,
                    projectDir,
                ).dex(classes + runtimeInputs, outputDir)
            }
        }

        val pipeline = BuildPipeline(
            executor,
            CppLinkExecutor(ndk, process, projectDir),
            dexer,
            Aapt2LinkExecutor(Aapt2Config(aapt2.absolutePath, androidJar.absolutePath, model.versionCode, model.version), process, projectDir, compiledResourcesPath),
            ApkSignerExecutor(
                ApkSignerConfig(
                    javaPath = java.absolutePath,
                    apksignerJarPath = signerJar.absolutePath,
                    keystorePath = spec.keystore.absolutePath,
                    keystorePassword = spec.storePassword,
                    keyAlias = spec.keyAlias,
                    keyPassword = spec.keyPassword,
                    minSdkVersion = target.minSdk,
                ),
                process,
                projectDir,
            ),
            nativeRuntimeLibraries = if (usesNative) {
                mapOf("lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/libc++_shared.so" to NativeSysroot.cppRuntime(cppRoot).absolutePath)
            } else {
                emptyMap()
            },
            jvmClassOutputDirectories = if (usesJvm) listOf(classesDir) else emptyList(),
            taskOrderResolver = { ids, dependencies -> NativeCore.planBuildOrder(ids, dependencies) },
        )
        onStage("Compilando e empacotando")
        val pipelineDescription = buildList {
            if (usesNative) add("Clang/NDK")
            if (usesJvm) add("Javac/Kotlin")
            if (usesJvm) add("D8")
            add("AAPT2")
            add("APK assembly")
            add("APK signing")
        }.joinToString(" → ")
        onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("STAGE", pipelineDescription))
        val result = pipeline.build(target, manifest.absolutePath, unsigned.absolutePath, File(buildDir, "intermediates").absolutePath)
        val elapsed = System.currentTimeMillis() - started
        result.steps.forEach { step ->
            onOutput(
                com.amatchstudio.code.buildengine.ProcessOutputEvent(
                    "TASK_STATUS",
                    "[${step.status}] ${step.stepName} (${step.durationMs} ms): ${step.log}",
                )
            )
        }
        if (!result.succeeded || !unsigned.isFile) {
            val failed = result.steps.lastOrNull { !it.succeeded }
            val summary = failed?.let { "A etapa '${it.stepName}' falhou." } ?: "Falha ao gerar o APK."
            return BuildOutcome(false, summary, result.steps, null, elapsed)
        }
        val temporaryFinalApk = File(buildDir, finalApk.name + ".tmp")
        unsigned.copyTo(temporaryFinalApk, overwrite = true)
        unsigned.delete()

        val archiveCheck = validateAndroidArchive(temporaryFinalApk, model.packageName, target.entryPoint, target.id, usesNative, usesJvm)
        if (archiveCheck != null) {
            temporaryFinalApk.delete()
            onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("ERROR", archiveCheck))
            return BuildOutcome(false, archiveCheck, result.steps, null, System.currentTimeMillis() - started)
        }
        Files.move(temporaryFinalApk.toPath(), finalApk.toPath(), StandardCopyOption.REPLACE_EXISTING)
        compileCache.markTaskSuccessful(buildCacheKey, buildFingerprint, listOf(finalApk))
        onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("TASK_STATUS", "[UP-TO-DATE] verify-package: PackageManager reconheceu o manifesto e os componentes do APK."))
        onOutput(com.amatchstudio.code.buildengine.ProcessOutputEvent("SUCCESS", "APK ${finalApk.name} criado e verificado."))
        return BuildOutcome(true, "APK ${variant.title} gerado e validado pelo PackageManager.", result.steps, finalApk, System.currentTimeMillis() - started)
    }


    /**
     * Asks Android's own PackageManager to parse the finished archive and checks the
     * payload expected from this target. A valid signature alone does not prove that
     * PackageManager can parse/install an APK.
     */
    private fun validateAndroidArchive(
        apk: File,
        expectedPackage: String,
        entryPoint: EntryPoint,
        targetId: String,
        usesNative: Boolean,
        usesJvm: Boolean,
    ): String? {
        if (!apk.isFile || apk.length() == 0L) return "APK final ausente ou vazio."

        try {
            ZipFile(apk).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") == null) {
                    return "APK inválido: AndroidManifest.xml não foi incluído."
                }
                if (usesJvm && zip.getEntry("classes.dex") == null) {
                    return "APK inválido: o target usa Java/Kotlin, mas classes.dex não foi empacotado."
                }
                if (usesNative && zip.getEntry("lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/lib$targetId.so") == null) {
                    return "APK inválido: biblioteca nativa lib$targetId.so ausente em ${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}."
                }
                if (usesNative && zip.getEntry("lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/libc++_shared.so") == null) {
                    return "APK inválido: runtime libc++_shared.so ausente em ${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}."
                }
            }
        } catch (error: Exception) {
            return "APK inválido: não foi possível ler a estrutura ZIP (${error.message ?: error.javaClass.simpleName})."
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
            return "O PackageManager Android não conseguiu analisar o APK: ${error.message ?: error.javaClass.simpleName}."
        } ?: return "APK rejeitado no pré-teste: o PackageManager Android não conseguiu ler o manifesto compilado."

        if (info.packageName != expectedPackage) {
            return "APK inválido: pacote interno '${info.packageName}' não corresponde a '$expectedPackage'."
        }

        val expectedActivity = if (entryPoint == EntryPoint.NATIVE_ACTIVITY) {
            "android.app.NativeActivity"
        } else {
            "$expectedPackage.MainActivity"
        }
        if (info.activities.orEmpty().none { it.name == expectedActivity && it.exported }) {
            return "APK inválido: Activity de entrada '$expectedActivity' não está exportada no manifesto."
        }

        val minSdk = info.applicationInfo?.minSdkVersion ?: 1
        if (Build.VERSION.SDK_INT < minSdk) {
            return "Este APK exige Android API $minSdk; este aparelho usa API ${Build.VERSION.SDK_INT}."
        }
        return null
    }

    private fun processRunnerForResources(
        aapt2: File,
        resourceDir: File,
        outputZip: File,
        projectDir: File,
    ): com.amatchstudio.code.buildengine.ProcessResult =
        RealProcessRunner().run(
            listOf(aapt2.absolutePath, "compile", "--dir", resourceDir.absolutePath, "-o", outputZip.absolutePath),
            projectDir,
        )

    private fun androidManifest(packageName: String, appName: String, minSdk: Int, targetSdk: Int, entryPoint: EntryPoint, targetId: String): String {
        require(packageName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))) { "Pacote inválido: $packageName" }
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
}
