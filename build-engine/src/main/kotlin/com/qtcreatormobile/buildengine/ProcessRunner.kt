package com.qtcreatormobile.buildengine

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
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

/** Codigo de saida usado (convencao do `timeout` do coreutils) quando o processo estourou o limite de tempo. */
const val EXIT_CODE_TIMED_OUT = 124

/**
 * Runner real com captura simultanea e streaming de stdout/stderr.
 *
 * Cada linha chega ao listener enquanto o compilador trabalha; a saida capturada continua
 * disponivel em ProcessResult para diagnosticos e testes. Protecoes contra travamento:
 *  - **limite de tempo** ([timeoutMillis]): um compilador pendurado e encerrado (e o build falha com
 *    uma mensagem clara) em vez de deixar o app esperando para sempre;
 *  - **stdin fechado**: uma ferramenta que tenta ler a entrada padrao recebe EOF em vez de bloquear;
 *  - **saida limitada** ([maxCapturedChars] por fluxo): uma ferramenta que despeja centenas de MB nao
 *    esgota a memoria. Fica o comeco da saida (onde aparecem os primeiros erros) e um aviso de quanto
 *    foi omitido. Linhas individuais maiores que [MAX_LINE_CHARS] sao truncadas.
 */
class RealProcessRunner(
    private val outputListener: ProcessOutputListener = ProcessOutputListener {},
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val maxCapturedChars: Int = DEFAULT_MAX_CAPTURED_CHARS,
) : EnvironmentProcessRunner {

    override fun run(command: List<String>, workingDir: File): ProcessResult =
        run(command, workingDir, emptyMap())

    override fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult {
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

        // Sem entrada: quem tentar ler stdin recebe EOF imediatamente.
        runCatching { process.outputStream.close() }

        val stdoutCapture = BoundedCapture(maxCapturedChars)
        val stderrCapture = BoundedCapture(maxCapturedChars)

        // Ler os dois pipes em paralelo evita deadlocks quando stderr enche; threads proprias tambem
        // permitem aplicar o limite de tempo na thread chamadora.
        val stdoutReader = thread(name = "process-stdout-reader", isDaemon = true) {
            runCatching { drain(process.inputStream, "STDOUT", stdoutCapture) }
        }
        val stderrReader = thread(name = "process-stderr-reader", isDaemon = true) {
            runCatching { drain(process.errorStream, "STDERR", stderrCapture) }
        }

        val finished = try {
            process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) killProcess(process)

        // Apos o fim (ou a morte) do processo os leitores chegam ao EOF; o limite evita esperar para
        // sempre se um processo-filho herdou o pipe e continua vivo.
        stdoutReader.join(READER_JOIN_MILLIS)
        stderrReader.join(READER_JOIN_MILLIS)

        val stderrText = stderrCapture.text()
        return if (finished) {
            val exitCode = process.exitValue()
            emit("EXIT", "exitCode=$exitCode")
            ProcessResult(exitCode, stdoutCapture.text(), stderrText)
        } else {
            val message = "O processo '${command.firstOrNull()}' excedeu o limite de ${timeoutMillis / 1000} s e foi encerrado."
            emit("STDERR", message)
            emit("EXIT", "exitCode=$EXIT_CODE_TIMED_OUT")
            ProcessResult(
                exitCode = EXIT_CODE_TIMED_OUT,
                stdout = stdoutCapture.text(),
                stderr = (if (stderrText.isEmpty()) "" else stderrText + "\n") + message,
            )
        }
    }

    private fun killProcess(process: Process) {
        process.destroy()
        val exitedGracefully = try {
            process.waitFor(GRACEFUL_KILL_MILLIS, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!exitedGracefully) {
            // Tambem encerra processos-filho (ex.: o JVM lancado por um script wrapper).
            runCatching { process.descendants().forEach { it.destroyForcibly() } }
            process.destroyForcibly()
            runCatching { process.waitFor(GRACEFUL_KILL_MILLIS, TimeUnit.MILLISECONDS) }
        }
    }

    /** Le [stream] por linhas: cada linha vai ao listener e, normalizada com `\n`, para [capture]. */
    private fun drain(stream: InputStream, channel: String, capture: BoundedCapture) {
        stream.reader().use { reader ->
            val line = StringBuilder()
            var truncated = false
            fun flush() {
                if (truncated) line.append(LINE_TRUNCATED_MARKER)
                val text = line.toString()
                capture.appendLine(text)
                emit(channel, text)
                line.setLength(0)
                truncated = false
            }
            val chunk = CharArray(8 * 1024)
            while (true) {
                val read = reader.read(chunk)
                if (read < 0) break
                for (i in 0 until read) {
                    when (val c = chunk[i]) {
                        '\n' -> flush()
                        '\r' -> Unit
                        else -> if (line.length < MAX_LINE_CHARS) line.append(c) else truncated = true
                    }
                }
            }
            if (line.isNotEmpty()) flush()
        }
    }

    private fun emit(channel: String, message: String) {
        runCatching {
            outputListener.onOutput(ProcessOutputEvent(channel, message))
        }
    }

    /** Guarda no maximo [max] caracteres do inicio de um fluxo; o resto e descartado e contado. */
    private class BoundedCapture(private val max: Int) {
        private val buffer = StringBuilder()
        private var dropped = 0L

        @Synchronized
        fun appendLine(line: String) {
            val total = line.length + 1
            val room = (max - buffer.length).coerceAtLeast(0)
            if (room >= total) {
                buffer.append(line).append('\n')
            } else {
                if (room > 0) buffer.append(line, 0, minOf(room, line.length))
                dropped += total - minOf(room, total)
            }
        }

        @Synchronized
        fun text(): String =
            if (dropped == 0L) buffer.toString() else "$buffer\n[... $dropped caracteres omitidos ...]\n"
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

    companion object {
        /** 20 minutos: folgado para compilar projetos grandes num celular, mas finito. */
        const val DEFAULT_TIMEOUT_MILLIS = 20L * 60L * 1000L

        /** ~2 milhoes de caracteres por fluxo (stdout/stderr). */
        const val DEFAULT_MAX_CAPTURED_CHARS = 2_000_000

        /** Linhas maiores que isto sao truncadas (um binario despejado em uma linha so, por exemplo). */
        const val MAX_LINE_CHARS = 64 * 1024

        private const val LINE_TRUNCATED_MARKER = " [...linha truncada]"
        private const val GRACEFUL_KILL_MILLIS = 3_000L
        private const val READER_JOIN_MILLIS = 5_000L
    }
}

/** Usa variaveis de ambiente se o runner suportar essa extensao. */
fun ProcessRunner.runWithEnv(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult =
    if (this is EnvironmentProcessRunner) run(command, workingDir, env) else run(command, workingDir)
