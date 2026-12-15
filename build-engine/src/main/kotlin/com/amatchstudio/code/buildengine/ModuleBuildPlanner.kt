package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.BuildModule
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspace

/**
 * Planeia a ordem dos modulos necessarios para construir um APK.
 *
 * O resultado e deterministico: dependencias de projeto aparecem antes dos modulos
 * que as consomem e modulos nao relacionados com o APK selecionado ficam de fora.
 */
data class ModuleBuildPlan(
    val application: BuildModule,
    val orderedModules: List<BuildModule>,
)

object ModuleBuildPlanner {
    fun plan(workspace: BuildWorkspace, applicationModuleId: String): ModuleBuildPlan {
        workspace.validate()
        val modulesById = workspace.modules.associateBy { it.id }
        val application = modulesById[applicationModuleId]
            ?: throw BuildEngineException("Modulo selecionado nao existe: '$applicationModuleId'.")
        if (application.type != BuildModuleType.ANDROID_APP) {
            throw BuildEngineException("O modulo '$applicationModuleId' nao e um android-app.")
        }

        val ordered = mutableListOf<BuildModule>()
        val completed = mutableSetOf<String>()
        val visiting = linkedSetOf<String>()

        fun visit(module: BuildModule) {
            if (module.id in completed) return
            if (module.id in visiting) {
                val cycle = (visiting.toList() + module.id).joinToString(" -> ")
                throw BuildEngineException("Ciclo entre modulos detectado: $cycle.")
            }
            visiting += module.id
            module.dependencies
                .asSequence()
                .filter { it.kind == BuildDependencyKind.PROJECT }
                .map { modulesById.getValue(it.notation) }
                .sortedBy { it.id }
                .forEach(::visit)
            visiting -= module.id
            completed += module.id
            ordered += module
        }

        visit(application)
        return ModuleBuildPlan(application, ordered)
    }
}
