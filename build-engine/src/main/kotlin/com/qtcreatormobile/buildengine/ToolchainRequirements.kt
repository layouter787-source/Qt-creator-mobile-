package com.qtcreatormobile.buildengine

import com.qtcreatormobile.projectmodel.TargetSources

/** Compiler requirements determined from the actual sources in a build target. */
data class ToolchainRequirements(
    val needsNative: Boolean,
    val needsJava: Boolean,
    val needsKotlin: Boolean,
) {
    val needsDexer: Boolean get() = needsJava || needsKotlin

    companion object {
        fun from(sources: TargetSources) = ToolchainRequirements(
            needsNative = sources.c.isNotEmpty() || sources.cpp.isNotEmpty(),
            needsJava = sources.java.isNotEmpty(),
            needsKotlin = sources.kotlin.isNotEmpty(),
        )
    }
}
