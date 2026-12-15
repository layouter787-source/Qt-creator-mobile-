package com.amatchstudio.code.projectmodel

import java.io.File

/** Utilitarios de arquivos de um projeto: arvore, nomes validos, deteccao de texto e busca. */
object ProjectFiles {
    const val MAX_EDITABLE_BYTES: Long = 2L * 1024 * 1024

    private val PROJECT_HIDDEN = setOf(".git", ".gradle", ".idea", ".DS_Store")
    private val ALL_FILES_HIDDEN = setOf(".git", ".DS_Store")

    /** Two complementary tree shapes: a focused project tree and the raw workspace file system. */
    enum class TreeMode { PROJECT, ALL_FILES }
    enum class TreeSort { NAME, TYPE }

    /** Uma linha da arvore de arquivos. [depth] 0 = filho direto da raiz. */
    data class Entry(val file: File, val depth: Int, val isDirectory: Boolean)

    data class SearchHit(val file: File, val line: Int, val text: String)

    /** Nome valido para criar/renomear um arquivo ou pasta (sem separadores nem "."/".."). */
    fun isValidEntryName(name: String): Boolean =
        name.isNotBlank() && name.length <= 100 && name != "." && name != ".." &&
            '/' !in name && '\\' !in name && '\u0000' !in name &&
            name.none { it in charArrayOf(':', '*', '?', '"', '<', '>', '|') }

    /** True se [file] e um arquivo de texto pequeno o bastante para o editor (sem bytes nulos). */
    fun isEditableText(file: File): Boolean {
        if (!file.isFile || file.length() > MAX_EDITABLE_BYTES) return false
        return runCatching {
            file.inputStream().use { input ->
                val head = ByteArray(8000)
                val read = input.read(head)
                (0 until maxOf(read, 0)).none { head[it] == 0.toByte() }
            }
        }.getOrDefault(false)
    }

    private fun visibleChildren(dir: File, mode: TreeMode, sort: TreeSort = TreeSort.NAME): List<File> =
        (dir.listFiles() ?: emptyArray())
            .filter { child ->
                val hidden = if (mode == TreeMode.PROJECT) child.name in PROJECT_HIDDEN else child.name in ALL_FILES_HIDDEN
                !hidden && (mode == TreeMode.ALL_FILES || !(child.isDirectory && child.name == "build"))
            }
            .sortedWith(
                compareBy<File>({ !it.isDirectory })
                    .thenBy { if (sort == TreeSort.TYPE && it.isFile) it.extension.lowercase() else "" }
                    .thenBy { it.name.lowercase() }
            )

    /** Lista a árvore como linhas planas; só desce nas pastas de [expanded] (caminhos absolutos). */
    fun visibleTree(
        root: File,
        expanded: Set<String>,
        mode: TreeMode = TreeMode.PROJECT,
        sort: TreeSort = TreeSort.NAME,
    ): List<Entry> {
        val rows = mutableListOf<Entry>()
        val rootPath = runCatching { root.canonicalFile.toPath() }.getOrNull() ?: return rows
        val visited = HashSet<String>()

        fun walk(dir: File, depth: Int) {
            val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: return
            if (!canonical.toPath().startsWith(rootPath) || !visited.add(canonical.path)) return
            for (child in visibleChildren(canonical, mode, sort)) {
                val isDirectory = child.isDirectory
                rows += Entry(child, depth, isDirectory)
                if (isDirectory && child.absolutePath in expanded) walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return rows
    }

    /**
     * Returns the canonical paths of visible directories. The traversal is bounded and guards against
     * symlink loops, so "Expand all" cannot recurse forever or enumerate an unbounded external tree.
     */
    fun allDirectories(root: File, mode: TreeMode = TreeMode.PROJECT, maxDirectories: Int = 2_000): Set<String> {
        val result = LinkedHashSet<String>()
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return result
        val rootPath = rootCanonical.toPath()
        val visited = HashSet<String>()

        fun walk(dir: File, depth: Int) {
            if (depth >= 64 || result.size >= maxDirectories) return
            val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: return
            if (!canonical.toPath().startsWith(rootPath) || !visited.add(canonical.path)) return
            for (child in visibleChildren(canonical, mode)) {
                if (!child.isDirectory) continue
                result += child.absolutePath
                if (result.size >= maxDirectories) break
                walk(child, depth + 1)
                if (result.size >= maxDirectories) break
            }
        }
        walk(rootCanonical, 0)
        return result
    }

    /** Compatibilidade com chamadores antigos que expõem a pasta build por um booleano. */
    fun visibleTree(root: File, expanded: Set<String>, showBuild: Boolean): List<Entry> =
        visibleTree(root, expanded, if (showBuild) TreeMode.ALL_FILES else TreeMode.PROJECT)

    /** Todos os arquivos editaveis do projeto (para "ir para arquivo" e busca), sem a pasta build. */
    fun allTextFiles(root: File, limit: Int = 5000): List<File> =
        root.walkTopDown()
            .onEnter { it.name !in PROJECT_HIDDEN && !(it != root && it.name == "build") }
            .filter { it.isFile && isEditableText(it) }
            .take(limit)
            .toList()

    /** Busca [query] nos arquivos de texto do projeto. [line] e 1-based. */
    fun search(root: File, query: String, ignoreCase: Boolean = true, maxHits: Int = 300): List<SearchHit> {
        if (query.isEmpty()) return emptyList()
        val hits = mutableListOf<SearchHit>()
        for (file in allTextFiles(root)) {
            val lines = runCatching { file.readLines() }.getOrNull() ?: continue
            for ((index, text) in lines.withIndex()) {
                if (text.contains(query, ignoreCase)) {
                    hits += SearchHit(file, index + 1, text.trim().take(200))
                    if (hits.size >= maxHits) return hits
                }
            }
        }
        return hits
    }

    /** Caminho de [file] relativo a [root], sempre com '/'. */
    fun relativePath(root: File, file: File): String =
        file.relativeTo(root).path.replace(File.separatorChar, '/')
}
