package com.amatchstudio.code.ai

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProbeProcessTest {
    @Test
    fun compatibilityProbeKillsChildAndPropagatesInterruption() {
        assertInterruptedProbeStopsChild { state ->
            AgentCompatibilityProbe.check(state, timeoutMs = 30_000)
        }
    }

    @Test
    fun authenticationProbeKillsChildAndPropagatesInterruption() {
        assertInterruptedProbeStopsChild { state -> AgentAuthProbe.check(state) }
    }

    private fun assertInterruptedProbeStopsChild(
        probe: (AgentExecutableState) -> AgentExecutableState,
    ) {
        val directory = Files.createTempDirectory("amatch-agent-probe-test").toFile()
        try {
            val pidFile = File(directory, "child.pid")
            val executable = File(directory, "fake-agent")
            val safePidPath = pidFile.absolutePath.replace("'", "'\\''")
            executable.writeText(
                "#!/bin/sh\nprintf '%s\\n' \"${'$'}${'$'}\" > '$safePidPath'\nexec /bin/sleep 30\n"
            )
            assertTrue(executable.setExecutable(true))
            val state = AgentExecutableState(
                agent = ExternalAgent.CODEX,
                executable = executable,
                available = true,
                compatible = true,
            )
            val wasInterrupted = AtomicBoolean(false)
            val interruptFlagRestored = AtomicBoolean(false)
            val thread = Thread {
                try {
                    probe(state)
                } catch (_: InterruptedException) {
                    wasInterrupted.set(true)
                    interruptFlagRestored.set(Thread.currentThread().isInterrupted)
                }
            }
            thread.start()

            val deadline = System.nanoTime() + 5_000_000_000L
            while (!pidFile.isFile && System.nanoTime() < deadline) Thread.sleep(10)
            assertTrue("probe child did not start", pidFile.isFile)
            val pid = pidFile.readText().trim().toLong()

            thread.interrupt()
            thread.join(3_000)

            assertFalse("probe thread did not exit", thread.isAlive)
            assertTrue("interruption was swallowed", wasInterrupted.get())
            assertTrue("interrupt status was not restored", interruptFlagRestored.get())
            val childStillAlive = ProcessHandle.of(pid).orElse(null)?.isAlive == true
            assertFalse("probe child survived interruption", childStillAlive)
        } finally {
            directory.deleteRecursively()
        }
    }
}
