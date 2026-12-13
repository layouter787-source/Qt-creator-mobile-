package com.qtcreatormobile.app.ide

import android.app.Application
import com.qtcreatormobile.buildengine.Aapt2Config
import com.qtcreatormobile.buildengine.Aapt2LinkExecutor
import com.qtcreatormobile.buildengine.ApkSignerConfig
import com.qtcreatormobile.buildengine.ApkSignerExecutor
import com.qtcreatormobile.buildengine.BuildPipeline
import com.qtcreatormobile.buildengine.CompositeTaskExecutor
import com.qtcreatormobile.buildengine.CppLinkExecutor
import com.qtcreatormobile.buildengine.CppTaskExecutor
import com.qtcreatormobile.buildengine.D8Config
import com.qtcreatormobile.buildengine.D8Executor
import com.qtcreatormobile.buildengine.DebugKeystoreDefaults
import com.qtcreatormobile.buildengine.DebugKeystoreProvisioner
import com.qtcreatormobile.buildengine.Dexer
import com.qtcreatormobile.buildengine.JavaCompileCommandBuilder
import com.qtcreatormobile.buildengine.JavaTaskExecutor
import com.qtcreatormobile.buildengine.JavaToolchainConfig
import com.qtcreatormobile.buildengine.KotlinCompileCommandBuilder
import com.qtcreatormobile.buildengine.KotlinTaskExecutor
import com.qtcreatormobile.buildengine.KotlinToolchainConfig
import com.qtcreatormobile.buildengine.NdkConfig
import com.qtcreatormobile.buildengine.PackagingLayout
import com.qtcreatormobile.buildengine.PackagingStepResult
import com.qtcreatormobile.buildengine.PipelineStepResult
import com.qtcreatormobile.buildengine.RealProcessRunner
import com.qtcreatormobile.buildengine.ToolchainLayout
import com.qtcreatormobile.projectmodel.AndroidSdkLevels
import com.qtcreatormobile.projectmodel.EntryPoint
import com.qtcreatormobile.projectmodel.Language
import com.qtcreatormobile.projectmodel.ProjectModelLoader
import com.qtcreatormobile.projectmodel.ProjectTemplates
import java.io.File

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
) {
    val fullLog: String
        get() = steps.joinToString("\n\n") { "[${if (it.succeeded) "OK" else "ERRO"}] ${it.stepName}\n${it.log}".trimEnd() }
}

/** Compila projetos no aparelho usando Clang, JDK, Kotlin CLI, D8 e AAPT2. */
class ProjectBuilder(private val app: Application) {

    fun build(
        projectDir: File,
        variant: BuildVariant,
        signing: SigningSpec?,
        onOutput: (com.qtcreatormobile.buildengine.ProcessOutputEvent) -> Unit = {},
        onStage: (String) -> Unit = {},
    ): BuildOutcome {
        val started = System.currentTimeMillis()
        return try {
            execute(projectDir, variant, signing, onOutput, onStage, started)
        } catch (e: Exception) {
            val message = e.message ?: "Falha ao compilar o projeto."
            onOutput(com.qtcreatormobile.buildengine.ProcessOutputEvent("ERROR", message))
            BuildOutcome(false, message, emptyList(), null, System.currentTimeMillis() - started)
        }
    }

    private fun execute(
        projectDir: File,
        variant: BuildVariant,
        signing: SigningSpec?,
        onOutput: (com.qtcreatormobile.buildengine.ProcessOutputEvent) -> Unit,
        onStage: (String) -> Unit,
        started: Long,
    ): BuildOutcome {
        onStage("Lendo o projeto")
        onOutput(com.qtcreatormobile.buildengine.ProcessOutputEvent("INFO", "Build ${variant.title} started for ${projectDir.name}."))
        val model = ProjectModelLoader.loadFromFile(File(projectDir, "qtcm.project.yaml"))
        val declared = model.targets.firstOrNull() ?: error("O projeto precisa ter pelo menos um target.")
        check(declared.id.matches(Regex("[A-Za-z0-9_-]+"))) { "ID de target inválido: ${declared.id}" }
        check(declared.minSdk in AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK) {
            "minSdk deve estar entre API ${AndroidSdkLevels.MIN_API} e ${AndroidSdkLevels.COMPILE_SDK}."
        }
        check(declared.compileSdk == AndroidSdkLevels.COMPILE_SDK) {
            "compileSdk disponível neste ambiente: API ${AndroidSdkLevels.COMPILE_SDK}."
        }
        check(declared.targetSdk in declared.minSdk..declared.compileSdk) {
            "targetSdk deve estar entre minSdk e compileSdk."
        }
        if (variant == BuildVariant.RELEASE) {
            checkNotNull(signing) { "Para o build Release escolha uma chave de assinatura (Configurações > Gerenciador de keystore)." }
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

        val target = declared.copy(
            sources = declared.sources.copy(
                c = expand(declared.sources.c),
                cpp = expand(declared.sources.cpp),
                java = expand(declared.sources.java),
                kotlin = expand(declared.sources.kotlin),
            ),
        )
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
        val java = File(javaRoot, PackagingLayout.JAVA_BINARY)
        val androidJar = File(packagingRoot, PackagingLayout.ANDROID_JAR)
        val d8Jar = File(packagingRoot, PackagingLayout.D8_JAR)
        val signerJar = File(packagingRoot, PackagingLayout.APKSIGNER_JAR)
        val aapt2 = File(packagingRoot, PackagingLayout.AAPT2_BINARY)
        listOf(java, androidJar, d8Jar, aapt2).forEach {
            check(it.isFile) { "Ferramenta ausente: ${it.name}. Reinstale o ambiente em Configurações." }
        }

        val usesNative = target.sources.c.isNotEmpty() || target.sources.cpp.isNotEmpty()
        val clang = File(cppRoot, "usr/bin/clang")
        val sysroot = File(cppRoot, "sysroot")
        if (usesNative) {
            check(clang.isFile && File(sysroot, "usr/include/android/native_activity.h").isFile) {
                "Toolchain C/C++ ou headers do NDK não estão instalados."
            }
        }

        val kotlinCompilerJar = File(kotlinRoot, "lib/kotlin-compiler.jar")
        val kotlinPreloaderJar = File(kotlinRoot, "lib/kotlin-preloader.jar")
        if (target.sources.java.isNotEmpty() || target.sources.kotlin.isNotEmpty()) {
            check(
                File(javaRoot, PackagingLayout.JAVAC_BINARY).isFile &&
                    File(javaRoot, PackagingLayout.JVM_LIBRARY).isFile
            ) { "OpenJDK Android 25 incompleto. Reinstale o ambiente Java em Configurações." }
        }

        if (target.sources.kotlin.isNotEmpty()) {
            check(kotlinCompilerJar.isFile && kotlinPreloaderJar.isFile) {
                "O compilador Kotlin está incompleto. Reinstale o suporte Kotlin em Configurações."
            }
        }

        // Older projects and imported source trees also receive a default icon without overwriting user artwork.
        ProjectTemplates.ensureDefaultLauncherIcons(projectDir)
        val buildDir = File(projectDir, "build")
        buildDir.mkdirs()
        val manifest = File(buildDir, "AndroidManifest.xml")
        val resourceDir = File(projectDir, "res")
        val compiledResources = File(buildDir, "compiled-resources.zip")
        compiledResources.delete()
        val compiledResourcesPath = if (resourceDir.isDirectory && (resourceDir.listFiles()?.isNotEmpty() == true)) {
            onStage("Compilando recursos Android")
            val compileResources = processRunnerForResources(aapt2, resourceDir, compiledResources, projectDir)
            check(compileResources.succeeded) {
                "Falha ao compilar recursos Android (AAPT2): ${compileResources.stderr.ifBlank { compileResources.stdout }}"
            }
            compiledResources.absolutePath
        } else null
        manifest.writeText(androidManifest(model.packageName, model.name, target.minSdk, target.targetSdk, target.entryPoint, target.id))
        val unsigned = File(buildDir, "${target.id}-${variant.label}-unsigned.apk")
        unsigned.delete()
        File(buildDir, "dex").deleteRecursively()
        File(buildDir, "intermediates").deleteRecursively()

        onOutput(com.qtcreatormobile.buildengine.ProcessOutputEvent("INFO", "Toolchains and packaging tools validated."))
        val process = RealProcessRunner(
            com.qtcreatormobile.buildengine.ProcessOutputListener(onOutput),
        )
        val libs = File(kotlinRoot, "compose-libs").listFiles()?.filter { it.extension == "jar" }.orEmpty()
        val composeJars = libs.filter { !it.name.startsWith("kotlin-compose-compiler-plugin") }.map { it.absolutePath }
        val kotlinPlugin = libs.firstOrNull { it.name.startsWith("kotlin-compose-compiler-plugin") }?.absolutePath
        val usesCompose = target.sources.kotlin.any { File(projectDir, it).readText().contains("androidx.compose") }
        val runtimeJars = composeJars.filter { path ->
            usesCompose || File(path).name.startsWith("kotlin-stdlib")
        }
        val androidClasspath = listOf(androidJar.absolutePath) + composeJars
        val classesDir = File(buildDir, "intermediates/${target.id}/classes")
        val ndk = NdkConfig(clang.absolutePath, sysroot.absolutePath, apiLevel = target.minSdk)
        val javaConfig = JavaToolchainConfig(
            javaPath = java.absolutePath,
            androidJarPath = androidJar.absolutePath,
            classOutputDir = classesDir.absolutePath,
            projectSources = target.sources.java,
            classpathJars = composeJars,
        )
        val kotlinConfig = KotlinToolchainConfig(
            javaPath = java.absolutePath,
            kotlinHome = kotlinRoot.absolutePath,
            classpathJars = androidClasspath,
            composeCompilerPluginJar = if (usesCompose) kotlinPlugin else null,
            classOutputDir = classesDir.absolutePath,
            projectSources = target.sources.kotlin,
            javaSourceStubs = target.sources.java,
        )

        // Probes reais: a presenca do ficheiro nao prova que o runtime/modulo do compilador arranca.
        if (target.sources.java.isNotEmpty()) {
            val probe = process.run(JavaCompileCommandBuilder.versionCommand(java.absolutePath), projectDir)
            check(probe.succeeded) {
                "O compilador Java do JDK nao iniciou (modulo jdk.compiler). ${probe.stderr.ifBlank { probe.stdout }}"
            }
        }
        if (target.sources.kotlin.isNotEmpty()) {
            val probe = process.run(KotlinCompileCommandBuilder.versionCommand(kotlinConfig), projectDir)
            check(probe.succeeded) {
                "O compilador Kotlin nao iniciou pelo runtime Java. Verifique os ficheiros lib/kotlin-*.jar. ${probe.stderr.ifBlank { probe.stdout }}"
            }
        }

        val executor = CompositeTaskExecutor(
            cppExecutor = CppTaskExecutor(ndk, process, projectDir),
            javaExecutor = JavaTaskExecutor(javaConfig, process, projectDir),
            kotlinExecutor = KotlinTaskExecutor(kotlinConfig, process, projectDir),
        )
        val dexer = object : Dexer {
            override fun dex(classFilePaths: List<String>, outputDir: String): PackagingStepResult {
                val classes = classesDir.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.absolutePath }.toList()
                return D8Executor(D8Config(java.absolutePath, d8Jar.absolutePath), process, projectDir).dex(classes + runtimeJars, outputDir)
            }
        }

        val spec = if (variant == BuildVariant.RELEASE) {
            signing!!
        } else {
            onStage("Preparando a chave de debug")
            val debugKeystore = File(packagingRoot, PackagingLayout.DEBUG_KEYSTORE)
            DebugKeystoreProvisioner(debugKeystore.absolutePath).ensureAvailable()
            SigningSpec(debugKeystore, DebugKeystoreDefaults.STORE_PASSWORD, DebugKeystoreDefaults.KEY_ALIAS, DebugKeystoreDefaults.KEY_PASSWORD)
        }
        check(spec.keystore.isFile) { "Keystore não encontrado: ${spec.keystore.name}" }

        val pipeline = BuildPipeline(
            executor,
            CppLinkExecutor(ndk, process, projectDir),
            dexer,
            Aapt2LinkExecutor(Aapt2Config(aapt2.absolutePath, androidJar.absolutePath), process, projectDir, compiledResourcesPath),
            ApkSignerExecutor(
                ApkSignerConfig(java.absolutePath, signerJar.absolutePath, spec.keystore.absolutePath, spec.storePassword, spec.keyAlias, spec.keyPassword),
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
        onOutput(com.qtcreatormobile.buildengine.ProcessOutputEvent("STAGE", "Compiling sources, linking native code, running D8/AAPT2, assembling and signing APK."))
        val result = pipeline.build(target, manifest.absolutePath, unsigned.absolutePath, File(buildDir, "intermediates").absolutePath)
        val elapsed = System.currentTimeMillis() - started
        result.steps.forEach { step ->
            onOutput(
                com.qtcreatormobile.buildengine.ProcessOutputEvent(
                    if (step.succeeded) "STEP_OK" else "STEP_ERROR",
                    "${step.stepName}: ${step.log}",
                )
            )
        }
        if (!result.succeeded || !unsigned.isFile) {
            val failed = result.steps.lastOrNull { !it.succeeded }
            val summary = failed?.let { "A etapa '${it.stepName}' falhou." } ?: "Falha ao gerar o APK."
            return BuildOutcome(false, summary, result.steps, null, elapsed)
        }
        val finalApk = File(buildDir, "${target.id}-${variant.label}.apk")
        unsigned.copyTo(finalApk, overwrite = true)
        unsigned.delete()
        onOutput(com.qtcreatormobile.buildengine.ProcessOutputEvent("SUCCESS", "APK ${finalApk.name} generated successfully."))
        return BuildOutcome(true, "APK ${variant.title} gerado.", result.steps, finalApk, System.currentTimeMillis() - started)
    }

    private fun processRunnerForResources(
        aapt2: File,
        resourceDir: File,
        outputZip: File,
        projectDir: File,
    ): com.qtcreatormobile.buildengine.ProcessResult =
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
    <application android:label="$escapedName" android:icon="@mipmap/ic_launcher" android:roundIcon="@mipmap/ic_launcher" android:hasCode="${!native}" android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity android:name="$activity" android:exported="true">
            <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
            $nativeMeta
        </activity>
    </application>
</manifest>
"""
    }
}
