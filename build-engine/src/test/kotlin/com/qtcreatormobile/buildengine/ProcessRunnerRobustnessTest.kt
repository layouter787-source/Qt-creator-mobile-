package com.qtcreatormobile.buildengine

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Usa /bin/sh; nos ambientes sem ele (ex.: Windows) os testes simplesmente nao rodam. */
class ProcessRunnerRobustnessTest {

    private val sh = File("/bin/sh")
    private val dir: File = Files.createTempDirectory("runner").toFile()

    @Test
    fun `processo pendurado e encerrado no limite de tempo`() {
        if (!sh.exists()) return
        val started = System.nanoTime()
        val result = RealProcessRunner(timeoutMillis = 700).run(listOf("/bin/sh", "-c", "sleep 30"), dir)
        val elapsedSeconds = (System.nanoTime() - started) / 1_000_000_000.0

        assertEquals(EXIT_CODE_TIMED_OUT, result.exitCode)
        assertTrue(result.stderr.contains("excedeu o limite"), result.stderr)
        assertTrue(elapsedSeconds < 15, "demorou $elapsedSeconds s para encerrar")
    }

    @Test
    fun `quem le a entrada padrao recebe EOF em vez de travar`() {
        if (!sh.exists()) return
        val result = RealProcessRunner(timeoutMillis = 10_000).run(listOf("/bin/sh", "-c", "cat; echo fim"), dir)
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(result.stdout.contains("fim"))
    }

    @Test
    fun `saida enorme e limitada e informa quanto foi omitido`() {
        if (!sh.exists()) return
        val result = RealProcessRunner(timeoutMillis = 30_000, maxCapturedChars = 10_000)
            .run(listOf("/bin/sh", "-c", "head -c 200000 /dev/zero | tr '\\0' 'a'"), dir)
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(result.stdout.length < 11_000, "stdout ficou com ${result.stdout.length} caracteres")
        assertTrue(result.stdout.contains("caracteres omitidos"))
    }

    @Test
    fun `stderr grande nao trava o processo e o codigo de saida e preservado`() {
        if (!sh.exists()) return
        val result = RealProcessRunner(timeoutMillis = 30_000)
            .run(listOf("/bin/sh", "-c", "head -c 300000 /dev/zero | tr '\\0' 'e' 1>&2; exit 3"), dir)
        assertEquals(3, result.exitCode)
        assertTrue(result.stderr.length >= 300_000)
    }

    @Test
    fun `binario inexistente continua virando falha normal`() {
        val result = RealProcessRunner().run(listOf("/nao/existe/compilador"), dir)
        assertEquals(EXIT_CODE_COMMAND_NOT_RUNNABLE, result.exitCode)
    }
}
