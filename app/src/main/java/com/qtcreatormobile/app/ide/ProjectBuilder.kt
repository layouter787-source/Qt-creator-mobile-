package com.qtcreatormobile.app.ide

import android.app.Application
import com.qtcreatormobile.buildengine.Aapt2Config
import com.qtcreatormobile.buildengine.Aapt2LinkExecutor
import com.qtcreatormobile.buildengine.ApkSignerConfig
import com.qtcreatormobile.buildengine.ApkSignerExecutor
import com.qtcreatormobile.buildengine.BuildPipeline
import com.qtcreatormobile.buildengine.BuildPlanner
import com.qtcreatormobile.buildengine.CompositeTaskExecutor
import com.qtcreatormobile.buildengine.CppLinkExecutor
import com.qtcreatormobile.buildengine.CppTaskExecutor
import com.qtcreatormobile.buildengine.D8Config
import com.qtcreatormobile.buildengine.D8Executor
import com.qtcreatormobile.buildengine.DebugKeystoreDefaults
import com.qtcreatormobile.buildengine.DebugKeystoreProvisioner
import com.qtcreatormobile.buildengine.HttpDownloader
import com.qtcreatormobile.buildengine.JdkInstaller
import com.qtcreatormobile.buildengine.Dexer
import com.qtcreatormobile.buildengine.JavaTaskExecutor
import com.qtcreatormobile.buildengine.JavaToolchainConfig
import com.qtcreatormobile.buildengine.KotlinTaskExecutor
import com.qtcreatormobile.buildengine.KotlinToolchainConfig
import com.qtcreatormobile.buildengine.NdkConfig
import com.qtcreatormobile.buildengine.NdkRuntimeLibrariesInstaller
import com.qtcreatormobile.buildengine.PackagingLayout
import com.qtcreatormobile.buildengine.PackagingToolsInstaller
import com.qtcreatormobile.buildengine.PackagingStepResult
import com.qtcreatormobile.buildengine.PipelineStepResult
import com.qtcreatormobile.buildengine.RealProcessRunner
import com.qtcreatormobile.buildengine.ToolchainLayout
import com.qtcreatormobile.buildengine.ToolchainRequirements
import com.qtcreatormobile.buildengine.Aapt2TermuxInstaller
import com.qtcreatormobile.buildengine.TermuxToolchainInstaller
import com.qtcreatormobile.projectmodel.AndroidSdkSupport
import com.qtcreatormobile.projectmodel.EntryPoint
import com.qtcreatormobile.projectmodel.Language
import com.qtcreatormobile.projectmodel.ProjectModelLoader
import com.qtcreatormobile.projectmodel.ProjectTemplates
import com.qtcreatormobile.projectmodel.ProjectLanguageDetector
import com.qtcreatormobile.projectmodel.Target
import com.qtcreatormobile.projectmodel.TargetSources
import com.qtcreatormobile.app.toolchain.BundledKotlinInstaller
import java.io.File

enum class BuildVariant(val label: String, val title: String) {
    DEBUG("debug", "Debug"),
    RELEASE("release", "Release"),
    NATIVE("native", "C/C++ isolado"),
}

/** Chave de assinatura de um build release. */
data class SigningSpec(
    val keystore: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
    val keystoreType: String? = null,
)

data class BuildOutcome(
    val succeeded: Boolean,
    val summary: String,
    val steps: List<PipelineStepResult>,
    val apk: File?,
    val durationMs: Long,
    val artifact: File? = null,
) {
    val fullLog: String
        get() = steps.joinToString("\n\n") { "[${if (it.succeeded) "OK" else "ERRO"}] ${it.stepName}\n${it.log}".trimEnd() }
}

/** Compila projetos inteiramente no aparelho, com as ferramentas instaladas (clang, javac, kotlinc, d8, aapt2, apksigner). */
class ProjectBuilder(private val app: Application) {

    fun build(
        projectDir: File,
        variant: BuildVariant,
        signing: SigningSpec?,
        onStage: (String) -> Unit = {},
    ): BuildOutcome {
        val started = System.currentTimeMillis()
        return try {
            execute(projectDir, variant, signing, onStage, started)
        } catch (e: Exception) {
            val details = buildString {
                appendLine(e.javaClass.name)
                appendLine(e.message ?: "Sem mensagem adicional.")
                append(e.stackTraceToString())
            }
            val failure = PipelineStepResult(
                stepName = "setup:${e.javaClass.simpleName}",
                succeeded = false,
                log = details,
            )
            BuildOutcome(
                succeeded = false,
                summary = e.message ?: "Falha ao preparar a compilação.",
                steps = listOf(failure),
                apk = null,
                durationMs = System.currentTimeMillis() - started,
            )
        }
    }

    /**
     * Combines manifest patterns with actual source files found under src/.
     * Adding a new .c/.cpp/.java/.kt file automatically activates its compiler.
     */
    private fun resolveTargetSources(projectDir: File, declared: Target): Target {
        fun expand(patterns: List<String>): List<String> = patterns.flatMap { pattern ->
            if ('*' !in pattern && '?' !in pattern && '{' !in pattern) {
                listOf(pattern)
            } else {
                val fs = projectDir.toPath().fileSystem
                val matcher = fs.getPathMatcher("glob:" + pattern)
                projectDir.walkTopDown()
                    .onEnter { it == projectDir || (it.name != "build" && !it.name.startsWith(".")) }
                    .filter { it.isFile }
                    .map { it.relativeTo(projectDir).path.replace(File.separatorChar, '/') }
                    .filter { matcher.matches(fs.getPath(it)) }
                    .toList()
            }
        }
        val discovered = projectDir.walkTopDown()
            .onEnter { it == projectDir || (it.name != "build" && !it.name.startsWith(".")) }
            .filter { it.isFile }
            .map { it.relativeTo(projectDir).path.replace(File.separatorChar, '/') }
            .filter { it.startsWith("src/") }
            .toList()

        fun merge(configured: List<String>, language: Language): List<String> =
            (expand(configured) + discovered.filter { ProjectLanguageDetector.languageForPath(it) == language })
                .distinct()
                .sorted()

        return declared.copy(
            sources = TargetSources(
                c = merge(declared.sources.c, Language.C),
                cpp = merge(declared.sources.cpp, Language.CPP),
                java = merge(declared.sources.java, Language.JAVA),
                kotlin = merge(declared.sources.kotlin, Language.KOTLIN),
            ),
        )
    }

    /** Build only the native shared library, without invoking Java/Kotlin or APK packaging. */
    private fun buildNativeModule(projectDir: File, onStage: (String) -> Unit): BuildOutcome {
        val started = System.currentTimeMillis()
        val steps = mutableListOf<PipelineStepResult>()
        return try {
            onStage("Detectando fontes C/C++")
            val model = ProjectModelLoader.loadFromFile(File(projectDir, "qtcm.project.yaml"))
            val declared = model.targets.firstOrNull() ?: error("O projeto precisa ter pelo menos um target.")
            val target = resolveTargetSources(projectDir, declared)
            val nativeSources = target.sources.c + target.sources.cpp
            check(nativeSources.isNotEmpty()) {
                "Nao foram encontrados ficheiros C/C++ em src/. Crie um ficheiro .c ou .cpp."
            }

            val projectRoot = projectDir.canonicalFile
            nativeSources.forEach { relative ->
                val source = File(projectDir, relative).canonicalFile
                check(source.toPath().startsWith(projectRoot.toPath()) && source.isFile) {
                    "Fonte nativa invalida: " + relative
                }
            }

            val cppRoot = File(File(app.filesDir, "toolchain"), ToolchainLayout.subdirFor(Language.CPP))
            val clang = File(cppRoot, "usr/bin/clang")
            val downloader = HttpDownloader()
            val alias = "/data/data/" + app.packageName + "/files/usr"
            if (!clang.isFile) {
                onStage("Preparando compilador C/C++")
                TermuxToolchainInstaller(prefixAlias = alias, downloader = downloader).install(cppRoot)
            }
            ensureNativeRuntimeLibraries(cppRoot, downloader, alias, onStage)

            val sysroot = File(cppRoot, "sysroot")
            val requiredHeader = if (target.entryPoint == EntryPoint.NATIVE_ACTIVITY) {
                File(sysroot, "usr/include/android/native_activity.h")
            } else {
                File(sysroot, "usr/include/jni.h")
            }
            check(
                clang.isFile && requiredHeader.isFile &&
                    File(sysroot, "usr/lib/aarch64-linux-android/libc++_shared.so").isFile
            ) {
                "O compilador C/C++ esta pronto, mas falta o NDK/sysroot. Importe o NDK em Configuracoes."
            }

            val nativeTarget = target.copy(
                sources = target.sources.copy(java = emptyList(), kotlin = emptyList()),
            )
            val graph = BuildPlanner.plan(nativeTarget, File(projectDir, "build/native-only").absolutePath)
            val ndk = NdkConfig(clang.absolutePath, sysroot.absolutePath, apiLevel = target.minSdk)
            val process = RealProcessRunner()
            val compiler = CppTaskExecutor(ndk, process, projectDir)
            val linker = CppLinkExecutor(ndk, process, projectDir)

            onStage("Compilando C/C++")
            for (task in graph.compileTasks) {
                val result = compiler.execute(task)
                steps += PipelineStepResult("compile:" + task.sourcePath, result.succeeded, result.log)
                if (!result.succeeded) {
                    return BuildOutcome(
                        false, "A compilacao nativa falhou em " + task.sourcePath,
                        steps, null, System.currentTimeMillis() - started,
                    )
                }
            }

            onStage("Ligando biblioteca nativa")
            val linkTask = graph.linkTasks.single()
            val linkResult = linker.execute(linkTask, graph)
            steps += PipelineStepResult("link:" + target.id, linkResult.succeeded, linkResult.log)
            val artifact = File(linkTask.outputPath)
            if (!linkResult.succeeded || !artifact.isFile) {
                return BuildOutcome(false, "Nao foi possivel gerar a biblioteca nativa.", steps, null, System.currentTimeMillis() - started)
            }
            steps += PipelineStepResult("artifact:" + artifact.name, true, "Biblioteca gerada em " + artifact.absolutePath)
            BuildOutcome(
                true, "Biblioteca C/C++ compilada: " + artifact.name,
                steps, null, System.currentTimeMillis() - started, artifact,
            )
        } catch (e: Exception) {
            steps += PipelineStepResult(
                "native-setup:" + e.javaClass.simpleName,
                false,
                e.javaClass.name + "\n" + (e.message ?: "Falha ao compilar C/C++.") + "\n" + e.stackTraceToString(),
            )
            BuildOutcome(false, e.message ?: "Falha ao compilar C/C++.", steps, null, System.currentTimeMillis() - started)
        }
    }

    private fun execute(projectDir: File, variant: BuildVariant, signing: SigningSpec?, onStage: (String) -> Unit, started: Long): BuildOutcome {
        if (variant == BuildVariant.NATIVE) return buildNativeModule(projectDir, onStage)
        onStage("Lendo o projeto")
        val model = ProjectModelLoader.loadFromFile(File(projectDir, "qtcm.project.yaml"))
        val declared = model.targets.firstOrNull() ?: error("O projeto precisa ter pelo menos um target.")
        check(declared.id.matches(Regex("[A-Za-z0-9_-]+"))) { "ID de target inválido: ${declared.id}" }
        check(declared.minSdk in AndroidSdkSupport.MIN_API..AndroidSdkSupport.MAX_STABLE_API) {
            "minSdk deve estar entre API 26 e API 36."
        }
        check(declared.compileSdk in AndroidSdkSupport.MIN_COMPILE_API..AndroidSdkSupport.MAX_STABLE_API) {
            "compileSdk deve ser API 34, 35 ou 36."
        }
        check(declared.targetSdk in declared.minSdk..declared.compileSdk) {
            "targetSdk deve ser igual ou superior a minSdk e nao pode exceder compileSdk."
        }
        if (variant == BuildVariant.RELEASE) {
            checkNotNull(signing) { "Para o build Release escolha uma chave de assinatura (Configurações > Gerenciador de keystore)." }
        }

        val target = resolveTargetSources(projectDir, declared)
        val all = target.sources.c + target.sources.cpp + target.sources.java + target.sources.kotlin
        check(all.isNotEmpty()) { "Nenhuma fonte encontrada. Confira os padrões em qtcm.project.yaml." }
        val canonicalProject = projectDir.canonicalFile
        all.forEach { relative ->
            val source = File(projectDir, relative).canonicalFile
            check(source.toPath().startsWith(canonicalProject.toPath())) { "Fonte fora da pasta do projeto: $relative" }
            check(source.isFile) { "Arquivo fonte não encontrado: $relative" }
        }

        val toolchain = File(app.filesDir, "toolchain")
        val javaRoot = File(toolchain, ToolchainLayout.subdirFor(Language.JAVA))
        val cppRoot = File(toolchain, ToolchainLayout.subdirFor(Language.CPP))
        val kotlinRoot = File(toolchain, ToolchainLayout.subdirFor(Language.KOTLIN))
        val packagingRoot = File(toolchain, PackagingLayout.SUBDIR)
        val java = File(javaRoot, "bin/java")
        val javac = File(javaRoot, "bin/javac")
        val androidJar = File(packagingRoot, PackagingLayout.androidJarName(declared.compileSdk))
        val d8Jar = File(packagingRoot, PackagingLayout.D8_JAR)
        val signerJar = File(packagingRoot, PackagingLayout.APKSIGNER_JAR)
        val aapt2 = File(packagingRoot, PackagingLayout.AAPT2_BINARY)
        val requirements = ToolchainRequirements.from(target.sources)
        val downloader = HttpDownloader()

        // JVM tools are only needed for Kotlin/Java compilation and D8.
        // APK signing runs in-process via apksig on the Android runtime (ART).
        if (requirements.needsDexer && (!java.isFile || (requirements.needsJava && !javac.isFile))) {
            onStage("Preparando Java Runtime")
            JdkInstaller(downloader = downloader).install(javaRoot)
        }
        if (requirements.needsDexer) check(java.isFile) { "Java Runtime nao foi instalado corretamente." }

        if (!aapt2.isFile) {
            onStage("Preparando AAPT2")
            val alias = "/data/data/" + app.packageName + "/files/usr"
            Aapt2TermuxInstaller(
                termuxRoot = cppRoot,
                termuxInstaller = TermuxToolchainInstaller(
                    rootPackage = "aapt2",
                    downloader = downloader,
                    prefixAlias = alias,
                ),
            ).install(packagingRoot)
        }
        onStage("Verificando ferramentas Android")
        PackagingToolsInstaller(platformApiLevel = declared.compileSdk, downloader = downloader).install(packagingRoot)

        if (requirements.needsJava) {
            check(javac.isFile) { "Este projeto contem fontes Java, mas javac nao esta instalado." }
        }
        if (requirements.needsDexer) {
            check(d8Jar.isFile) { "D8 nao esta instalado. As ferramentas Android estao incompletas." }
        }

        val usesCompose = target.sources.kotlin.any { relative ->
            val source = File(projectDir, relative).readText()
            "androidx.compose" in source || "@Composable" in source
        }
        if (requirements.needsKotlin) {
            onStage("Preparando Kotlin integrado")
            BundledKotlinInstaller(
                context = app,
                downloader = downloader,
                includeComposeDependencies = usesCompose,
            ).install(kotlinRoot)
        }
        val kotlinCompiler = File(kotlinRoot, "bin/kotlinc")
        if (requirements.needsKotlin) {
            check(kotlinCompiler.isFile) { "O compilador Kotlin integrado nao foi encontrado." }
        }

        val usesNative = requirements.needsNative
        val clang = File(cppRoot, "usr/bin/clang")
        val sysroot = File(cppRoot, "sysroot")
        if (usesNative) {
            val alias = "/data/data/" + app.packageName + "/files/usr"
            if (!clang.isFile) {
                onStage("Preparando compilador C/C++")
                TermuxToolchainInstaller(prefixAlias = alias, downloader = downloader).install(cppRoot)
            }
            ensureNativeRuntimeLibraries(cppRoot, downloader, alias, onStage)
            val requiredHeader = if (declared.entryPoint == EntryPoint.NATIVE_ACTIVITY) {
                File(sysroot, "usr/include/android/native_activity.h")
            } else {
                File(sysroot, "usr/include/jni.h")
            }
            check(
                clang.isFile && requiredHeader.isFile &&
                    File(sysroot, "usr/lib/aarch64-linux-android/libc++_shared.so").isFile
            ) {
                "O compilador C/C++ esta pronto, mas falta o NDK/sysroot. Importe o NDK em Configuracoes."
            }
        }
        check(androidJar.isFile && aapt2.isFile) {
            "As ferramentas de empacotamento Android nao estao completas."
        }

        ProjectTemplates.ensureLauncherResources(projectDir)
        val buildDir = File(projectDir, "build")
        buildDir.mkdirs()
        val manifest = File(buildDir, "AndroidManifest.xml")
        manifest.writeText(androidManifest(model.packageName, model.name, target.minSdk, target.targetSdk, target.entryPoint, target.id))
        val unsigned = File(buildDir, "${target.id}-${variant.label}-unsigned.apk")
        unsigned.delete()
        File(buildDir, "dex").deleteRecursively()
        File(buildDir, "intermediates").deleteRecursively()

        val process = RealProcessRunner()
        val libs = if (requirements.needsKotlin) {
            File(kotlinRoot, "compose-libs").listFiles()?.filter { it.extension == "jar" && it.length() > 0L }.orEmpty()
        } else {
            emptyList()
        }
        val composeJars = libs.filter { !it.name.startsWith("kotlin-compose-compiler-plugin") }.map { it.absolutePath }
        val kotlinPlugin = libs.firstOrNull { it.name.startsWith("kotlin-compose-compiler-plugin") }?.absolutePath
        // So empacota no dex o que o app usa: a stdlib do Kotlin e, se houver Compose, as bibliotecas dele.
        val runtimeJars = composeJars.filter { path ->
            usesCompose || File(path).name.startsWith("kotlin-stdlib")
        }
        val androidClasspath = listOf(androidJar.absolutePath) + composeJars
        val classesDir = File(buildDir, "intermediates/${target.id}/classes")
        val ndk = NdkConfig(clang.absolutePath, sysroot.absolutePath, apiLevel = target.minSdk)

        val executor = CompositeTaskExecutor(
            cppExecutor = if (requirements.needsNative) CppTaskExecutor(ndk, process, projectDir) else null,
            javaExecutor = if (requirements.needsJava) {
                JavaTaskExecutor(
                    JavaToolchainConfig(
                        javacPath = javac.absolutePath,
                        androidJarPath = androidJar.absolutePath,
                        classOutputDir = classesDir.absolutePath,
                        projectSources = target.sources.java,
                        classpathJars = if (requirements.needsKotlin) composeJars else emptyList(),
                    ),
                    process,
                    projectDir,
                )
            } else null,
            kotlinExecutor = if (requirements.needsKotlin) {
                KotlinTaskExecutor(
                    KotlinToolchainConfig(kotlinCompiler.absolutePath, javaRoot.absolutePath, androidClasspath, kotlinPlugin, classesDir.absolutePath, target.sources.kotlin, target.sources.java),
                    process,
                    projectDir,
                )
            } else null,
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
                ).dex(classes + runtimeJars, outputDir)
            }
        }

        val spec = if (variant == BuildVariant.RELEASE) {
            signing!!
        } else {
            onStage("Preparando a chave de debug")
            val debugKeystore = File(packagingRoot, PackagingLayout.DEBUG_KEYSTORE)
            DebugKeystoreProvisioner(debugKeystore.absolutePath).ensureAvailable()
            SigningSpec(debugKeystore, DebugKeystoreDefaults.STORE_PASSWORD, DebugKeystoreDefaults.KEY_ALIAS, DebugKeystoreDefaults.KEY_PASSWORD, "PKCS12")
        }
        check(spec.keystore.isFile) { "Keystore não encontrado: ${spec.keystore.name}" }

        val pipeline = BuildPipeline(
            executor,
            CppLinkExecutor(ndk, process, projectDir),
            dexer,
            Aapt2LinkExecutor(
                Aapt2Config(
                    aapt2Path = aapt2.absolutePath,
                    androidJarPath = androidJar.absolutePath,
                    resourcesDir = File(projectDir, "res").absolutePath,
                    minSdkVersion = target.minSdk,
                    targetSdkVersion = target.targetSdk,
                ),
                process,
                projectDir,
            ),
            ApkSignerExecutor(
                ApkSignerConfig(
                    java.absolutePath,
                    signerJar.absolutePath,
                    spec.keystore.absolutePath,
                    spec.storePassword,
                    spec.keyAlias,
                    spec.keyPassword,
                    spec.keystoreType,
                    target.minSdk,
                ),
                process,
                projectDir,
            ),
            nativeRuntimeLibraries = if (usesNative) {
                mapOf("lib/arm64-v8a/libc++_shared.so" to File(sysroot, "usr/lib/aarch64-linux-android/libc++_shared.so").absolutePath)
            } else {
                emptyMap()
            },
        )
        onStage("Compilando e empacotando")
        val result = pipeline.build(target, manifest.absolutePath, unsigned.absolutePath, File(buildDir, "intermediates").absolutePath)
        val elapsed = System.currentTimeMillis() - started
        if (!result.succeeded || !unsigned.isFile) {
            val failed = result.steps.lastOrNull { !it.succeeded }
            val summary = failed?.let { "A etapa '${it.stepName}' falhou." } ?: "Falha ao gerar o APK."
            return BuildOutcome(false, summary, result.steps, null, elapsed)
        }
        val finalApk = File(buildDir, "${target.id}-${variant.label}.apk")
        unsigned.copyTo(finalApk, overwrite = true)
        unsigned.delete()
        return BuildOutcome(true, "APK ${variant.title} gerado.", result.steps, finalApk, System.currentTimeMillis() - started)
    }

    /** Repairs older installations that had Clang but not its required Android static runtimes. */
    private fun ensureNativeRuntimeLibraries(
        cppRoot: File,
        downloader: com.qtcreatormobile.buildengine.Downloader,
        prefixAlias: String,
        onStage: (String) -> Unit,
    ) {
        val libDir = File(cppRoot, "usr/lib")
        if (NdkRuntimeLibrariesInstaller.REQUIRED_LIBRARIES.all { File(libDir, it).isFile && File(libDir, it).length() > 0L }) return
        onStage("Preparando bibliotecas de runtime do NDK")
        NdkRuntimeLibrariesInstaller(
            TermuxToolchainInstaller(
                rootPackage = "ndk-sysroot",
                downloader = downloader,
                prefixAlias = prefixAlias,
            )
        ).install(cppRoot)
    }

    private fun androidManifest(packageName: String, appName: String, minSdk: Int, targetSdk: Int, entryPoint: EntryPoint, targetId: String): String {
        require(packageName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))) { "Pacote inválido: $packageName" }
        val escapedName = appName.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
        val native = entryPoint == EntryPoint.NATIVE_ACTIVITY
        val activity = if (native) "android.app.NativeActivity" else ".MainActivity"
        val nativeMeta = if (native) "<meta-data android:name=\"android.app.lib_name\" android:value=\"$targetId\"/>" else ""
        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$packageName">
    <uses-sdk android:minSdkVersion="$minSdk" android:targetSdkVersion="$targetSdk" />
    <application android:label="$escapedName" android:hasCode="${!native}" android:icon="@mipmap/ic_launcher" android:roundIcon="@mipmap/ic_launcher" android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity android:name="$activity" android:exported="true">
            <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
            $nativeMeta
        </activity>
    </application>
</manifest>
"""
    }
}
