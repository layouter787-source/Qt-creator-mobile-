package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependency
import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ModuleBuildPlannerTest {
    private fun module(
        id: String,
        type: BuildModuleType = BuildModuleType.JAVA_LIBRARY,
        dependencies: List<BuildDependency> = emptyList(),
    ) = BuildModule(
        id = id,
        path = id,
        type = type,
        namespace = if (type.isAndroid) "com.example.$id" else null,
        minSdk = if (type.isAndroid) 26 else null,
        dependencies = dependencies,
    )

    @Test
    fun `orders transitive project dependencies before the Android application`() {
        val workspace = BuildWorkspace(
            schemaVersion = 1,
            name = "multi-module",
            modules = listOf(
                module("app", BuildModuleType.ANDROID_APP, listOf(BuildDependency(BuildDependencyKind.PROJECT, "feature"))),
                module("unused"),
                module("core"),
                module("feature", dependencies = listOf(BuildDependency(BuildDependencyKind.PROJECT, "core"))),
            ),
        )

        val plan = ModuleBuildPlanner.plan(workspace, "app")

        assertEquals(listOf("core", "feature", "app"), plan.orderedModules.map { it.id })
        assertEquals("app", plan.application.id)
    }

    @Test
    fun `builds a shared dependency only once`() {
        val workspace = BuildWorkspace(
            schemaVersion = 1,
            name = "shared-dependency",
            modules = listOf(
                module("app", BuildModuleType.ANDROID_APP, listOf(
                    BuildDependency(BuildDependencyKind.PROJECT, "feature"),
                    BuildDependency(BuildDependencyKind.PROJECT, "analytics"),
                )),
                module("feature", dependencies = listOf(BuildDependency(BuildDependencyKind.PROJECT, "core"))),
                module("analytics", dependencies = listOf(BuildDependency(BuildDependencyKind.PROJECT, "core"))),
                module("core"),
            ),
        )

        val plan = ModuleBuildPlanner.plan(workspace, "app")

        assertEquals(1, plan.orderedModules.count { it.id == "core" })
        assertEquals(4, plan.orderedModules.size)
    }

    @Test
    fun `detects cycles with a useful path`() {
        val workspace = BuildWorkspace(
            schemaVersion = 1,
            name = "cycle",
            modules = listOf(
                module("app", BuildModuleType.ANDROID_APP, listOf(BuildDependency(BuildDependencyKind.PROJECT, "core"))),
                module("core", dependencies = listOf(BuildDependency(BuildDependencyKind.PROJECT, "app"))),
            ),
        )

        val error = assertFailsWith<BuildEngineException> {
            ModuleBuildPlanner.plan(workspace, "app")
        }
        kotlin.test.assertTrue(error.message!!.contains("app -> core -> app"))
    }

    @Test
    fun `requires selected module to be an Android app`() {
        val workspace = BuildWorkspace(
            schemaVersion = 1,
            name = "library",
            modules = listOf(module("app", BuildModuleType.ANDROID_APP), module("core")),
        )

        assertFailsWith<BuildEngineException> {
            ModuleBuildPlanner.plan(workspace, "core")
        }
    }
}
