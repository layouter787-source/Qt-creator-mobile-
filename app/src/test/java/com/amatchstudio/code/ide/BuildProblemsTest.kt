package com.amatchstudio.code.ide

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildProblemsTest {
    private var id = 0L
    private fun line(channel: String, text: String) = BuildLogEntry(++id, 0, channel, text)

    @Test
    fun `lists each compiler error once with its file and line`() {
        val root = "/data/data/com.amatch/files/projects/App/"
        val log = listOf(
            line("COMMAND", "clang error: isto é um argumento"),
            line("STDERR", "${root}src/native/cor.cc:6:16: error: no type named 'integral'"),
            line("STDERR", "    6 | template <std::integral T>"),
            line("STDERR", "${root}src/java/a/Conta.java:14: error: ';' expected"),
            line("STDERR", "${root}src/kotlin/a/Main.kt:3:5: error: unresolved reference 'x'"),
            line("STDERR", "${root}src/kotlin/a/Main.kt:3:5: error: unresolved reference 'x'"),
            line("STDERR", "ld.lld: error: undefined symbol: soma"),
            line("TASK_STATUS", "[FAILED] compile:src/native/cor.cc (3 ms): ${root}src/native/cor.cc:6:16: error: outra vez"),
            line("ERROR", "A etapa falhou."),
        )
        assertEquals(
            listOf("no type named 'integral'" to "src/native/cor.cc:6", "';' expected" to "src/java/a/Conta.java:14", "unresolved reference 'x'" to "src/kotlin/a/Main.kt:3", "undefined symbol: soma" to ""),
            buildProblems(emptyList(), log, "App").map { it.name to it.detail },
        )
        assertEquals(listOf("A etapa falhou."), buildProblems(emptyList(), log.takeLast(1), "App").map { it.name })
    }

    @Test
    fun `a failed step keeps its status when the explanation has many lines`() {
        val task = BuildTaskStatus.parse("[FAILED] compile:src/a.cc (114490 ms): a.cc:6: error: x\n   6 | y\n1 error generated.")!!
        assertEquals("FAILED" to "compile:src/a.cc", task.status to task.name)
        assertEquals(3, task.detail.lines().size)
        assertEquals("aapt2-resources", BuildTaskStatus.parse("[RECOMPILED] aapt2-resources (4640 ms): ")!!.name)
        assertEquals("INFO", line("TASK_STATUS", "[RECOMPILED] compile:src/FailedException.java (3 ms): ").severity)
    }
}
