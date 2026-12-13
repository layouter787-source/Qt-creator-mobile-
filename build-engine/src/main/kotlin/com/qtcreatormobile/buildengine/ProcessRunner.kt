package com.qtcreatormobile.buildengine

import java.io.File
import java.io.IOException
import java.io.Reader
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ProcessResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val succeeded: Boolean get() = exitCode == 0
}

/**
 * Abstracao sobre "rodar um processo externo". Existe para que o build engine
 * possa ser testado sem depender de um compilador real instalado.
 */
interface ProcessRunner {
    fun run(command: List<String>, workingDir: File): ProcessResult
}

/**
 * Extensao OPCIONAL de [ProcessRunner] para quem precisa de variaveis de
 * ambiente (ex.: `kotlinc` exige `JAVA_HOME` no ambiente do processo). Interface
 * separada, em vez de acrescentar um parametro a [ProcessRunner], para nao
 * quebrar nenhuma implementacao ja escrita (fakes de teste inclusive).
 */
interface EnvironmentProcessRunner : ProcessRunner {
    fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult
}

/** Codigo de saida usado (convencao do shell) quando o programa nem chegou a ser executado. */
const val EXIT_CODE_COMMAND_NOT_RUNNABLE = 127

/** Codigo de saida usado (convencao do `timeout` do coreutils) quando o processo estourou o limite de tempo. */
const val EXIT_CODE_TIMED_OUT = 124

/**
 * Executa processos externos (compiladores, aapt2, etc.) com tres protecoes contra travamento:
 *  - **limite de tempo** ([timeoutMillis]): um compilador pendurado e encerrado (e o build falha com
 *    uma mensagem clara) em vez de deixar o app esperando para sempre;
 *  - **stdin fechado**: uma ferramenta que tenta ler a entrada padrao recebe EOF em vez de bloquear;
 *  - **saida limitada** ([maxCapturedChars] por fluxo): uma ferramenta que despeja centenas de MB
 *    nao esgota a memoria do app. Fica o comeco da saida (onde os primeiros erros aparecem) e um
 *    aviso de quanto foi omitido.
 */
class RealProcessRunner(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val maxCapturedChars: Int = DEFAULT_MAX_CAPTURED_CHARS,
) : EnvironmentProcessRunner {

    override fun run(command: List<String>, workingDir: File): ProcessResult = run(command, workingDir, emptyMap())

    override fun run(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult {
        val builder = ProcessBuilder(command).directory(workingDir)
        // Não alteramos MEMTAG_OPTIONS nem as opções de heap tagging do Android:
        // os executáveis nativos devem ser corrigidos para respeitar os ponteiros tagged.
        builder.environment().putAll(env)

        val process = try {
            builder.start()
        } catch (e: IOException) {
            // Binario ausente, sem permissao de execucao, etc. Vira uma falha NORMAL (que o
            // pipeline reporta na etapa certa), em vez de uma excecao que derruba tudo.
            return ProcessResult(
                exitCode = EXIT_CODE_COMMAND_NOT_RUNNABLE,
                stdout = "",
                stderr = "Nao foi possivel executar '${command.firstOrNull()}': ${e.message}",
            )
        }

        // Sem entrada: quem tentar ler stdin recebe EOF imediatamente.
        runCatching { process.outputStream.close() }

        // stdout e stderr sao lidos em paralelo, e em threads proprias, por dois motivos: ler um
        // depois do outro TRAVA o processo quando o segundo enche o pipe (~64 KB), e ler na thread
        // chamadora impediria de aplicar o limite de tempo.
        val stdoutCapture = BoundedCapture(maxCapturedChars)
        val stderrCapture = BoundedCapture(maxCapturedChars)
        val stdoutReader = thread(name = "process-stdout-reader", isDaemon = true) {
            runCatching { process.inputStream.reader().use { stdoutCapture.drain(it) } }
        }
        val stderrReader = thread(name = "process-stderr-reader", isDaemon = true) {
            runCatching { process.errorStream.reader().use { stderrCapture.drain(it) } }
        }

        val finished = try {
            process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            killProcess(process)
            false
        }
        if (!finished) killProcess(process)

        // Depois do fim (ou da morte) do processo os leitores chegam ao EOF; o limite evita esperar
        // para sempre se um processo-filho herdou o pipe e continua vivo.
        stdoutReader.join(READER_JOIN_MILLIS)
        stderrReader.join(READER_JOIN_MILLIS)

        val stderrText = stderrCapture.text()
        return if (finished) {
            ProcessResult(exitCode = process.exitValue(), stdout = stdoutCapture.text(), stderr = stderrText)
        } else {
            val seconds = timeoutMillis / 1000
            ProcessResult(
                exitCode = EXIT_CODE_TIMED_OUT,
                stdout = stdoutCapture.text(),
                stderr = (if (stderrText.isEmpty()) "" else stderrText + "\n") +
                    "O processo '${command.firstOrNull()}' excedeu o limite de $seconds s e foi encerrado.",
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
            // Tambem encerra os processos-filho (ex.: o JVM lancado por um script wrapper).
            runCatching { process.descendants().forEach { it.destroyForcibly() } }
            process.destroyForcibly()
            runCatching { process.waitFor(GRACEFUL_KILL_MILLIS, TimeUnit.MILLISECONDS) }
        }
    }

    /** Guarda no maximo [max] caracteres do inicio de um fluxo; o resto e descartado e contado. */
    private class BoundedCapture(private val max: Int) {
        private val buffer = StringBuilder()
        private var dropped = 0L

        fun drain(reader: Reader) {
            val chunk = CharArray(8 * 1024)
            while (true) {
                val read = reader.read(chunk)
                if (read < 0) break
                synchronized(this) {
                    val room = (max - buffer.length).coerceAtLeast(0)
                    val keep = minOf(read, room)
                    if (keep > 0) buffer.append(chunk, 0, keep)
                    dropped += (read - keep)
                }
            }
        }

        @Synchronized
        fun text(): String =
            if (dropped == 0L) buffer.toString() else "$buffer\n[... $dropped caracteres omitidos ...]"
    }

    companion object {
        /** 20 minutos: folgado para compilar projetos grandes num celular, mas finito. */
        const val DEFAULT_TIMEOUT_MILLIS = 20L * 60L * 1000L

        /** ~2 milhoes de caracteres por fluxo (stdout/stderr). */
        const val DEFAULT_MAX_CAPTURED_CHARS = 2_000_000

        private const val GRACEFUL_KILL_MILLIS = 3_000L
        private const val READER_JOIN_MILLIS = 5_000L
    }
}

/** Roda [this] com [env] se ele suportar ([EnvironmentProcessRunner]), senao ignora o ambiente (fakes de teste). */
fun ProcessRunner.runWithEnv(command: List<String>, workingDir: File, env: Map<String, String>): ProcessResult =
    if (this is EnvironmentProcessRunner) run(command, workingDir, env) else run(command, workingDir)
