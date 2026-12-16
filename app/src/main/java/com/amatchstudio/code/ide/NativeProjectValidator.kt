package com.amatchstudio.code.ide

import com.amatchstudio.code.core.NativeCore
import com.amatchstudio.code.projectmodel.EntryPoint
import com.amatchstudio.code.projectmodel.ProjectModel

/**
 * Converts the parsed manifest into a compact JNI contract. Project invariants are
 * enforced by native-core; YAML parsing remains a platform adapter for now.
 */
internal object NativeProjectValidator {
    fun validate(model: ProjectModel) {
        val encodedTargets = model.targets.map { target ->
            val languages = buildList {
                if (target.sources.c.isNotEmpty()) add("C")
                if (target.sources.cpp.isNotEmpty()) add("CPP")
                if (target.sources.java.isNotEmpty()) add("JAVA")
                if (target.sources.kotlin.isNotEmpty()) add("KOTLIN")
            }.joinToString(",")
            listOf(
                target.id,
                target.minSdk.toString(),
                target.targetSdk.toString(),
                target.compileSdk.toString(),
                target.entryPoint.name,
                languages,
            ).joinToString("\t")
        }.toTypedArray()
        val errors = NativeCore.validateProject(model.name, model.packageName, encodedTargets)
        check(errors.isEmpty()) { errors.joinToString("\n") }
    }
}
