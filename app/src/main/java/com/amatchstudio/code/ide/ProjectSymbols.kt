package com.amatchstudio.code.ide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Alimenta as sugestões do editor com as classes, funções e propriedades declaradas no projeto. */
internal object ProjectSymbols {
    private val SOURCES = setOf("kt", "kts", "java", "c", "cc", "cpp", "cxx", "h", "hpp", "js", "jsx", "ts", "tsx", "py", "dart", "rs", "go", "swift")
    private val SKIPPED = setOf("build", "node_modules", "dist", "out", "target", "vendor")
    private const val MAX_FILES = 3000
    private const val MAX_BYTES = 400_000L

    suspend fun index(root: File) = withContext(Dispatchers.IO) {
        EditorEngineBridge.clearIndex()
        root.walkTopDown()
            .onEnter { it == root || (!it.name.startsWith(".") && it.name !in SKIPPED) }
            .filter { it.isFile && it.extension.lowercase() in SOURCES && it.length() <= MAX_BYTES }
            .take(MAX_FILES)
            .forEach { file ->
                ensureActive()
                runCatching { update(file, file.readText()) }
            }
    }

    fun update(file: File, text: String) {
        if (file.extension.lowercase() in SOURCES) EditorEngineBridge.indexFile(file.absolutePath, text)
    }
}
