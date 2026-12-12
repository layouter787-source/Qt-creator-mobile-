package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.EntryPoint
import com.qtcreatormobile.projectmodel.Target
import com.qtcreatormobile.projectmodel.TargetSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BuildPlannerTest {

    @Test
    fun `plans one compile task per source and native link only for native sources`() {
        val target = Target(
            id = "app",
            type = "android-app",
            minSdk = 26,
            sources = TargetSources(
                cpp = listOf("src/native/a.cpp", "src/native/b.cpp"),
                kotlin = listOf("src/kotlin/Main.kt"),
            ),
            entryPoint = EntryPoint.KOTLIN_WRAPPER,
        )

        val graph = BuildPlanner.plan(target)

        assertEquals(3, graph.compileTasks.size)
        assertEquals(1, graph.linkTasks.size)
        assertEquals(
            graph.compileTasks.filter { it.language.name == "C" || it.language.name == "CPP" }
                .map { it.id }.toSet(),
            graph.linkTasks.single().inputTaskIds,
        )
    }

    @Test
    fun `Java and Kotlin only graph does not create a native link task`() {
        val target = Target(
            id = "app",
            type = "android-app",
            minSdk = 26,
            sources = TargetSources(
                java = listOf("src/java/Main.java"),
                kotlin = listOf("src/kotlin/Screen.kt"),
            ),
            entryPoint = EntryPoint.KOTLIN_WRAPPER,
        )

        val graph = BuildPlanner.plan(target)

        assertTrue(graph.linkTasks.isEmpty())
        assertTrue(graph.executionOrder().containsAll(graph.compileTasks.map { it.id }))
    }

    @Test
    fun `native link dependencies exclude Java and Kotlin tasks`() {
        val target = Target(
            id = "app",
            type = "android-app",
            minSdk = 26,
            sources = TargetSources(
                cpp = listOf("src/native/main.cpp"),
                java = listOf("src/java/Main.java"),
                kotlin = listOf("src/kotlin/Main.kt"),
            ),
            entryPoint = EntryPoint.KOTLIN_WRAPPER,
        )

        val graph = BuildPlanner.plan(target)

        assertEquals(
            setOf("compile:app:src/native/main.cpp"),
            graph.linkTasks.single().inputTaskIds,
        )
    }

    @Test
    fun `same basename in different folders produces distinct class outputs`() {
        val target = Target(
            id = "app",
            type = "android-app",
            minSdk = 26,
            sources = TargetSources(
                java = listOf("src/one/Main.java", "src/two/Main.java"),
            ),
            entryPoint = EntryPoint.KOTLIN_WRAPPER,
        )

        val outputs = BuildPlanner.plan(target).compileTasks.map { it.outputPath }

        assertEquals(2, outputs.distinct().size)
        assertNotEquals(outputs[0], outputs[1])
    }

    @Test
    fun `execution order runs native compile before link`() {
        val target = Target(
            id = "app",
            type = "android-app",
            minSdk = 26,
            sources = TargetSources(cpp = listOf("src/native/a.cpp")),
            entryPoint = EntryPoint.NATIVE_ACTIVITY,
        )

        val graph = BuildPlanner.plan(target)
        val order = graph.executionOrder()

        assertTrue(order.indexOf(graph.compileTasks.single().id) < order.indexOf("link:app"))
    }

    @Test
    fun `execution order rejects unknown dependencies`() {
        val graph = TaskGraph(
            compileTasks = emptyList(),
            linkTasks = listOf(LinkTask("link:app", "app", setOf("missing"), "out.so")),
        )

        assertFailsWith<BuildEngineException> { graph.executionOrder() }
    }
}
