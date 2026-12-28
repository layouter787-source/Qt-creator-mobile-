package com.amatchstudio.code.buildengine

import java.io.File

/**
 * Faz os compiladores Java arrancarem depressa. Cada um corre poucos segundos, e quase todo esse tempo ia para
 * carregar as mesmas classes: com um arquivo de classes partilhadas (CDS), o Kotlin demora cerca de metade.
 */
internal object JvmLaunch {
    private val TOOLS = mapOf(
        "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler" to "kotlinc",
        "jdk.compiler/com.sun.tools.javac.Main" to "javac",
        "com.android.tools.r8.D8" to "d8",
    )
    /** Acima disto, a compilação dura o suficiente para o otimizador completo da JVM compensar. */
    private const val SMALL_COMMAND = 150

    /** Devolve [command] com as opções de arranque, ou sem alterações se não for uma ferramenta conhecida. */
    fun tune(command: List<String>, createBase: (List<String>) -> Unit): List<String> {
        val java = command.firstOrNull()?.let(::File)?.takeIf { it.name == "java" } ?: return command
        val tool = command.firstNotNullOfOrNull(TOOLS::get) ?: return command
        val options = mutableListOf("-XX:+UseSerialGC")
        if (command.size < SMALL_COMMAND) options += "-XX:TieredStopAtLevel=1"
        val server = java.absoluteFile.parentFile?.parentFile?.let { File(it, "lib/server") }
        // Um "-version" carrega poucas classes e estragaria o arquivo para as compilações a sério.
        if (server?.isDirectory == true && server.canWrite() && "-version" !in command && hasBase(server, java, createBase)) {
            options += listOf(
                "-XX:+AutoCreateSharedArchive",
                "-XX:SharedArchiveFile=" + File(server, "amatch-$tool.jsa").path,
                // Um arquivo inválido é refeito pela própria JVM; os avisos só confundiriam o diagnóstico.
                "-Xlog:disable",
            )
        }
        return listOf(command.first()) + options + command.drop(1)
    }

    /** O OpenJDK do Termux vem sem o arquivo base, de que os das ferramentas dependem. */
    @Synchronized
    private fun hasBase(server: File, java: File, createBase: (List<String>) -> Unit): Boolean {
        val base = File(server, "classes.jsa")
        val failed = File(server, "amatch-base.failed")
        if (!base.isFile && !failed.isFile) {
            // Só recebe o nome final quando está completo: a app pode ser fechada a meio.
            val partial = File(server, "classes.jsa.part")
            runCatching { createBase(listOf(java.path, "-Xshare:dump", "-XX:SharedArchiveFile=${partial.path}")) }
            if (!partial.isFile || !partial.renameTo(base)) failed.createNewFile()
        }
        return base.isFile
    }
}
