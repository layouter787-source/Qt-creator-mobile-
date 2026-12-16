package com.amatchstudio.code.core

import java.io.File

/**
 * Thin platform boundary for the native C++ domain modules.
 *
 * This class is an Android/JNI adapter only. Project policy and build graph
 * validation live in the native-core C++ library.
 */
internal object NativeCore {
    private const val REQUIRED_ABI_VERSION = 1

    private val loadResult = runCatching {
        System.loadLibrary("amatch_core")
    }

    fun ensureLoaded() {
        check(loadResult.isSuccess) {
            "Não foi possível carregar o núcleo C++ da AMATCH. Verifica a instalação do módulo nativo."
        }
        val actual = nativeAbiVersion()
        check(actual == REQUIRED_ABI_VERSION) {
            "Versão JNI incompatível: ABI recebida diferente da ABI esperada."
        }
    }

    fun version(): String {
        ensureLoaded()
        return nativeCoreVersion()
    }

    fun isSafeWorkspacePath(workspaceRoot: File, relativePath: String): Boolean {
        ensureLoaded()
        return nativeIsSafeWorkspacePath(workspaceRoot.absolutePath, relativePath)
    }

    /**
     * Returns a deterministic topological order. Each pair contains (task, prerequisite).
     * Invalid identifiers, missing dependencies and cycles are rejected in C++.
     */
    fun planBuildOrder(
        taskIds: List<String>,
        dependencies: List<Pair<String, String>>,
    ): List<String> {
        ensureLoaded()
        val encoded = dependencies.map { pair -> pair.first + "\t" + pair.second }
        return nativePlanBuildOrder(taskIds.toTypedArray(), encoded.toTypedArray()).toList()
    }

    private external fun nativeAbiVersion(): Int
    private external fun nativeCoreVersion(): String
    private external fun nativeIsSafeWorkspacePath(root: String, relativePath: String): Boolean
    private external fun nativePlanBuildOrder(taskIds: Array<String>, dependencyPairs: Array<String>): Array<String>
}
