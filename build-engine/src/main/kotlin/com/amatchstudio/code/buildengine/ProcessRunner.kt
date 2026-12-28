package com.amatchstudio.code.buildengine

import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

data class ProcessResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val succeeded: Boolean get() = exitCode == 0
}

/** Evento emitido enquanto um processo corre, sem esperar pelo fim do compilador. */
data class ProcessOutputEvent(
    val channel: String,
    val message: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

fun interface ProcessOutputListener {
    fun onOutput(event: ProcessOutputEvent)
}

/**
 * Abstracao sobre "rodar um processo externo". Existe para que o build engine
 * possa ser testado sem depender de um compilador real instalado.
 */
interface ProcessRunner {
    fun run(command: List<String>, workingDir: File): ProcessResult
}

/** Extensao opcional para executores que precisam de variaveis de ambiente. */
interface EnvironmentProcessRunner : ProcessRunner {
    fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult
}

/** Codigo de saida usado quando o programa nem chegou a ser executado. */
const val EXIT_CODE_COMMAND_NOT_RUNNABLE = 127

/**
 * Runner real com captura simultanea e streaming de stdout/stderr.
 *
 * Cada linha chega ao listener enquanto o compilador trabalha; a mesma saida
 * completa continua disponivel em ProcessResult para diagnosticos e testes.
 */
class RealProcessRunner(
    private val outputListener: ProcessOutputListener = ProcessOutputListener {},
) : EnvironmentProcessRunner {

    override fun run(command: List<String>, workingDir: File): ProcessResult =
        run(command, workingDir, emptyMap())

    override fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult {
        val launched = JvmLaunch.tune(command) { base ->
            emit("STAGE", "A preparar o Java para arrancar mais depressa (só uma vez)")
            execute(base, workingDir, env)
        }
        return execute(launched, workingDir, env)
    }

    private fun execute(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult {
        emit("COMMAND", formatCommand(command))
        val builder = ProcessBuilder(command).directory(workingDir)
        // Nao alteramos MEMTAG_OPTIONS nem opcoes de heap tagging do Android.
        builder.environment().putAll(env)

        val process = try {
            builder.start()
        } catch (error: IOException) {
            val message = "Nao foi possivel executar '${command.firstOrNull()}': ${error.message}"
            emit("STDERR", message)
            emit("EXIT", "exitCode=$EXIT_CODE_COMMAND_NOT_RUNNABLE")
            return ProcessResult(EXIT_CODE_COMMAND_NOT_RUNNABLE, "", message)
        }

        val stdout = java.util.concurrent.atomic.AtomicReference("")
        val stderr = java.util.concurrent.atomic.AtomicReference("")

        // Ler os dois pipes em paralelo evita deadlocks quando stderr enche.
        val stdoutReader = thread(name = "process-stdout-reader") {
            stdout.set(drain(process.inputStream, "STDOUT"))
        }
        val stderrReader = thread(name = "process-stderr-reader") {
            stderr.set(drain(process.errorStream, "STDERR"))
        }

        stdoutReader.join()
        stderrReader.join()
        val exitCode = process.waitFor()
        emit("EXIT", "exitCode=$exitCode")
        return ProcessResult(exitCode, stdout.get(), stderr.get())
    }

    private fun drain(stream: InputStream, channel: String): String {
        val result = StringBuilder()
        stream.bufferedReader().use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                // O AAPT2 escreve isto por cada recurso novo mesmo quando corre tudo bem.
                if ("No package ID 7f found for resource ID" in line) continue
                result.append(line).append('\n')
                emit(channel, line)
            }
        }
        return result.toString()
    }

    private fun emit(channel: String, message: String) {
        runCatching {
            outputListener.onOutput(ProcessOutputEvent(channel, message))
        }
    }

    /** Nao grava senhas passadas como argumentos para ferramentas de assinatura. */
    private fun formatCommand(command: List<String>): String {
        val sensitiveOptions = setOf("--ks-pass", "--key-pass", "--storepass", "--keypass")
        var redactNext = false
        return command.joinToString(" ") { argument ->
            val rendered = when {
                redactNext -> {
                    redactNext = false
                    "***"
                }
                argument in sensitiveOptions -> {
                    redactNext = true
                    argument
                }
                argument.startsWith("pass:") -> "pass:***"
                argument.startsWith("--ks-pass=") -> "--ks-pass=***"
                argument.startsWith("--key-pass=") -> "--key-pass=***"
                argument.startsWith("--storepass=") -> "--storepass=***"
                argument.startsWith("--keypass=") -> "--keypass=***"
                else -> argument
            }
            if (argument in sensitiveOptions) redactNext = true
            rendered
        }
    }
}

/** Usa variaveis de ambiente se o runner suportar essa extensao. */
fun ProcessRunner.runWithEnv(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult =
    if (this is EnvironmentProcessRunner) run(command, workingDir, env) else run(command, workingDir)
