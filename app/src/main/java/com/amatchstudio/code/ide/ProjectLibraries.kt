package com.amatchstudio.code.ide

import com.amatchstudio.code.buildengine.KotlinLibraries
import com.amatchstudio.code.projectmodel.BuildDependency
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspace
import java.io.File

/** Bibliotecas de um projeto simples, sem `amatch.build.yaml`: deduzem-se dos imports. */
internal object ProjectLibraries {
    fun requiredBy(root: File): List<BuildDependency> = KotlinLibraries.requiredBy(
        File(root, "src").walkTopDown().onEnter { it.name != "build" }.filter { it.isFile && it.extension in setOf("kt", "java") }.asIterable(),
    )

    fun workspaceFor(root: File, name: String, packageName: String, minSdk: Int) = BuildWorkspace(
        BuildWorkspace.CURRENT_SCHEMA_VERSION,
        name,
        listOf(BuildModule("app", ".", BuildModuleType.ANDROID_APP, packageName, minSdk, requiredBy(root))),
    )
}
