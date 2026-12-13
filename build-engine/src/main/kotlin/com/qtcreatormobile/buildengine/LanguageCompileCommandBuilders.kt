package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
import java.io.File

/** Inicia javac pelo runtime Android usando o modulo jdk.compiler, sem o launcher javac. */
object JavaCompileCommandBuilder {
    private const val JAVAC_MAIN = "jdk.compiler/com.sun.tools.javac.Main"

    fun versionCommand(javaPath: String): List<String> =
        listOf(javaPath, "-m", JAVAC_MAIN, "-version")

    fun build(task: CompileTask, config: JavaToolchainConfig, sourcePaths: List<String> = listOf(task.sourcePath)): List<String> {
        require(task.language == Language.JAVA) {
            "JavaCompileCommandBuilder so aceita tarefas de linguagem JAVA, recebeu: ${task.language}"
        }
        val outputDir = File(task.outputPath).parentFile?.path ?: "."
        val classpath = listOfNotNull(config.androidJarPath, config.classOutputDir) + config.classpathJars

        return buildList {
            add(config.javaPath)
            addAll(listOf("-m", JAVAC_MAIN))
            if (classpath.isNotEmpty()) addAll(listOf("-classpath", classpath.joinToString(File.pathSeparator)))
            addAll(listOf("-d", outputDir))
            addAll(sourcePaths)
        }
    }
}

/**
 * Inicia o compilador Kotlin pela cadeia JVM usada pelo launcher oficial,
 * sem executar bin/kotlinc nem depender de /usr/bin/env ou Bash no Android.
 */
object KotlinCompileCommandBuilder {
    private const val PRELOADER_MAIN = "org.jetbrains.kotlin.preloading.Preloader"
    private const val COMPILER_MAIN = "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"

    private fun launcherPrefix(config: KotlinToolchainConfig): List<String> = buildList {
        add(config.javaPath)
        add("-Xmx512M")
        add("-Xms128M")
        add("-Dkotlin.home=${config.kotlinHome}")
        // Kotlin 2.5.0's official launcher adds these flags when running on JDK 24+.
        // They permit the compiler's JNI use and avoid unsafe-memory-access denial on JDK 25.
        add("--enable-native-access=ALL-UNNAMED")
        add("--sun-misc-unsafe-memory-access=allow")
        // The IDE captures output instead of using a native terminal.
        add("-Djansi.mode=strip")
        add("-Djansi.graceful=true")
        add("-Djansi.mode=strip")
        add("-Djansi.graceful=true")
        add("-cp")
        add(File(config.kotlinHome, "lib/kotlin-preloader.jar").absolutePath)
        add(PRELOADER_MAIN)
        add("-cp")
        add(File(config.kotlinHome, "lib/kotlin-compiler.jar").absolutePath)
        add(COMPILER_MAIN)
    }

    fun versionCommand(config: KotlinToolchainConfig): List<String> =
        launcherPrefix(config) + "-version"

    fun build(task: CompileTask, config: KotlinToolchainConfig, sourcePaths: List<String> = listOf(task.sourcePath)): List<String> {
        require(task.language == Language.KOTLIN) {
            "KotlinCompileCommandBuilder so aceita tarefas de linguagem KOTLIN, recebeu: ${task.language}"
        }
        val outputDir = File(task.outputPath).parentFile?.path ?: "."

        return buildList {
            addAll(launcherPrefix(config))
            val classpath = config.classpathJars + listOfNotNull(config.classOutputDir)
            if (classpath.isNotEmpty()) {
                add("-classpath")
                add(classpath.joinToString(File.pathSeparator))
            }
            config.composeCompilerPluginJar?.let { add("-Xplugin=$it") }
            add("-d")
            add(outputDir)
            addAll(sourcePaths)
            addAll(config.javaSourceStubs)
        }
    }
}
