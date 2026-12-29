package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File

/** Inicia javac pelo runtime Android usando o modulo jdk.compiler, sem o launcher javac. */
object JavaCompileCommandBuilder {
    private const val JAVAC_MAIN = "jdk.compiler/com.sun.tools.javac.Main"
    private const val ANDROID_JAVA_RELEASE = "21"

    fun versionCommand(javaPath: String): List<String> =
        listOf(javaPath, "-m", JAVAC_MAIN, "-version")

    fun build(task: CompileTask, config: JavaToolchainConfig, sourcePaths: List<String> = listOf(task.sourcePath)): List<String> {
        require(task.language == Language.JAVA) {
            "JavaCompileCommandBuilder só aceita tarefas de linguagem JAVA, recebeu: ${task.language}"
        }
        val outputDir = config.classOutputDir?.takeIf { it.isNotBlank() } ?: File(task.outputPath).parentFile?.path ?: "."
        val classpath = listOfNotNull(config.androidJarPath, config.classOutputDir) + config.classpathJars

        return buildList {
            add(config.javaPath)
            addAll(listOf("-m", JAVAC_MAIN))
            // O mais recente que o Android aceita; o D8 converte o que os Android antigos não têm.
            addAll(listOf("--release", ANDROID_JAVA_RELEASE))
            if (classpath.isNotEmpty()) addAll(listOf("-classpath", classpath.joinToString(File.pathSeparator)))
            addAll(listOf("-d", outputDir))
            addAll(sourcePaths)
        }
    }
}

/**
 * Inicia o compilador Kotlin diretamente na JVM. O Preloader do launcher oficial usa um carregador de classes
 * próprio, que impediria o arquivo de classes partilhadas de [JvmLaunch]. Funciona sem executar bin/kotlinc nem depender de /usr/bin/env ou Bash no Android.
 */
object KotlinCompileCommandBuilder {
    private const val ANDROID_JAVA_RELEASE = "21"
    private const val COMPILER_MAIN = "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler"

    private fun launcherPrefix(config: KotlinToolchainConfig): List<String> = buildList {
        add(config.javaPath)
        add("-Xmx512M")
        add("-Xms128M")
        add("-Dkotlin.home=${config.kotlinHome}")
        // Match the official Kotlin 2.5.0 launcher on JDK 24+ (this app uses OpenJDK 25).
        add("--enable-native-access=ALL-UNNAMED")
        add("--sun-misc-unsafe-memory-access=allow")
        // Output is captured by the IDE, so ANSI colors and native terminal detection are unnecessary.
        // Sem cores o compilador nem tenta carregar a biblioteca do terminal, que é de outro Linux e falha no Android.
        add("-Dkotlin.colors.enabled=false")
        add("-cp")
        add(File(config.kotlinHome, "lib/kotlin-compiler.jar").absolutePath)
        add(COMPILER_MAIN)
    }

    fun versionCommand(config: KotlinToolchainConfig): List<String> =
        launcherPrefix(config) + "-version"

    fun build(task: CompileTask, config: KotlinToolchainConfig, sourcePaths: List<String> = listOf(task.sourcePath)): List<String> {
        require(task.language == Language.KOTLIN) {
            "KotlinCompileCommandBuilder só aceita tarefas de linguagem KOTLIN, recebeu: ${task.language}"
        }
        val outputDir = config.classOutputDir?.takeIf { it.isNotBlank() } ?: File(task.outputPath).parentFile?.path ?: "."

        return buildList {
            addAll(launcherPrefix(config))
            val classpath = config.classpathJars + listOfNotNull(config.classOutputDir)
            add("-jvm-target")
            add(ANDROID_JAVA_RELEASE)
            config.moduleName?.takeIf(String::isNotBlank)?.let {
                add("-module-name")
                add(it)
            }
            if (classpath.isNotEmpty()) {
                add("-classpath")
                add(classpath.joinToString(File.pathSeparator))
            }
            config.friendPaths.filter(String::isNotBlank).distinct().takeIf { paths -> paths.isNotEmpty() }?.let {
                add("-Xfriend-paths=${it.joinToString(File.pathSeparator)}")
            }
            config.compilerPlugins.forEach { add("-Xplugin=$it") }
            add("-d")
            add(outputDir)
            addAll(sourcePaths)
            addAll(config.javaSourceStubs)
        }
    }
}
