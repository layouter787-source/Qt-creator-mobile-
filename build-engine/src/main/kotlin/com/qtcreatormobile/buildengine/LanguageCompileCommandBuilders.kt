package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.Language
import java.io.File

/** Monta a linha de comando do javac para compilar um unico .java, sem executar nada. */
object JavaCompileCommandBuilder {

    fun build(task: CompileTask, config: JavaToolchainConfig, sourcePaths: List<String> = listOf(task.sourcePath)): List<String> {
        require(task.language == Language.JAVA) {
            "JavaCompileCommandBuilder so aceita tarefas de linguagem JAVA, recebeu: ${task.language}"
        }

        val outputDir = File(task.outputPath).parentFile?.path ?: "."

        return buildList {
            add(config.javacPath)
            val classpath = (listOfNotNull(config.androidJarPath) + config.classpathJars + listOfNotNull(config.classOutputDir))
                .distinct()
                .joinToString(File.pathSeparator)
            if (classpath.isNotEmpty()) addAll(listOf("-classpath", classpath))
            addAll(listOf("-d", outputDir))
            addAll(sourcePaths)
        }
    }
}

/**
 * Monta a linha de comando do kotlinc para compilar um unico .kt, incluindo
 * o classpath de Compose/Material3 e o plugin compilador do Compose quando
 * configurados. NAO inclui `JAVA_HOME` (variavel de ambiente, nao argumento).
 */
object KotlinCompileCommandBuilder {

    fun build(task: CompileTask, config: KotlinToolchainConfig, sourcePaths: List<String> = listOf(task.sourcePath)): List<String> {
        require(task.language == Language.KOTLIN) {
            "KotlinCompileCommandBuilder so aceita tarefas de linguagem KOTLIN, recebeu: ${task.language}"
        }

        val outputDir = File(task.outputPath).parentFile?.path ?: "."

        val compilerHome = File(config.kotlincPath).parentFile?.parentFile
            ?: throw BuildEngineException("Kotlin compiler home ausente.")
        val javaExecutable = File(config.javaHome, "bin/java")
        val compilerLibDir = File(compilerHome, "lib")
        // The desktop Kotlin distribution ships Jansi and the JLine Jansi provider.
        // They try to extract/load a glibc Linux .so on Android (Bionic), which fails with
        // "libc.so.6 not found". The compiler itself does not need an interactive terminal.
        // Exclude the complete Jansi integration family, not just the jansi-*.jar filename.
        val compilerJars = compilerLibDir.listFiles { file ->
            val name = file.name.lowercase()
            file.isFile &&
                file.extension.equals("jar", ignoreCase = true) &&
                !name.contains("jansi") &&
                !name.contains("jline-native") &&
                !Regex("""jline-terminal-(jansi|jna|jni)-.*""").matches(name)
        }?.sortedBy { it.name }.orEmpty()
        if (compilerJars.isEmpty()) {
            throw BuildEngineException(
                "Kotlin compiler libraries not found or no Android-compatible JARs in: ${compilerLibDir.absolutePath}"
            )
        }
        // Never fall back to a wildcard classpath: it would re-introduce Jansi/JLine native
        // providers that were deliberately excluded above.
        val compilerClasspath = compilerJars.joinToString(File.pathSeparator) { it.absolutePath }
        return buildList {
            add(javaExecutable.absolutePath)
            add("-Dkotlin.home=" + compilerHome.absolutePath)
            add("-Djansi.graceful=true")
            add("-Djansi.mode=strip")
            add("-Dorg.jline.terminal.dumb=true")
            add("-Djava.awt.headless=true")
            add("-cp")
            add(compilerClasspath)
            add("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
            val classpath = config.classpathJars + listOfNotNull(config.classOutputDir)
            if (classpath.isNotEmpty()) {
                add("-classpath")
                add(classpath.joinToString(File.pathSeparator))
            }
            config.composeCompilerPluginJar?.let {
                add("-Xplugin=$it")
            }
            add("-d")
            add(outputDir)
            addAll(sourcePaths)
            addAll(config.javaSourceStubs)
        }
    }
}
