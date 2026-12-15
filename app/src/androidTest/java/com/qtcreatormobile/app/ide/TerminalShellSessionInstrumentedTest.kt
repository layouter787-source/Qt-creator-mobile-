package com.qtcreatormobile.app.ide

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalShellSessionInstrumentedTest {
    @Test
    fun interactiveShellStartsReadyAndCtrlCLeavesItUsable() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = File(context.cacheDir, "terminal-pty-interrupt").apply { mkdirs() }
        val session = TerminalShellSession.create(context, workspace)

        try {
            awaitDirectory(session, workspace.canonicalPath)
            assertTrue("The interactive shell should be ready for input.", session.status.value.running)

            session.sendControlBytes("sleep 30\n".toByteArray(Charsets.UTF_8))
            delay(500)
            session.interrupt()
            session.sendControlBytes("cd /\n".toByteArray(Charsets.UTF_8))
            awaitDirectory(session, "/")
            assertTrue("The shell should accept commands after Ctrl+C.", session.status.value.running)
        } finally {
            session.close()
        }
    }

    @Test
    fun sessionsKeepTheirWorkingDirectoriesIndependent() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val firstWorkspace = File(context.cacheDir, "terminal-pty-session-one").apply { mkdirs() }
        val secondWorkspace = File(context.cacheDir, "terminal-pty-session-two").apply { mkdirs() }
        val first = TerminalShellSession.create(context, firstWorkspace)
        val second = TerminalShellSession.create(context, secondWorkspace)

        try {
            awaitDirectory(first, firstWorkspace.canonicalPath)
            awaitDirectory(second, secondWorkspace.canonicalPath)

            first.sendControlBytes("cd /\n".toByteArray(Charsets.UTF_8))
            awaitDirectory(first, "/")
            assertEquals(secondWorkspace.canonicalPath, second.status.value.workingDirectory)
            assertTrue(second.status.value.running)
        } finally {
            first.close()
            second.close()
        }
    }

    private suspend fun awaitDirectory(session: TerminalShellSession, expected: String) {
        withTimeout(10_000) {
            while (session.status.value.workingDirectory != expected) delay(50)
        }
        assertEquals(expected, session.status.value.workingDirectory)
    }
}
