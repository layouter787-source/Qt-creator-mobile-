package com.amatchstudio.code.ide

import com.amatchstudio.code.core.NativeCore
import java.io.File

/** Compose-facing DTOs; all workspace traversal/search rules execute in native-core C++. */
internal object NativeWorkspaceFiles {
    enum class TreeMode { PROJECT, ALL_FILES }
    enum class TreeSort { NAME, TYPE }
    data class Entry(val file: File, val depth: Int, val isDirectory: Boolean)
    data class SearchHit(val file: File, val line: Int, val text: String)
    const val MAX_EDITABLE_BYTES: Long = 2L * 1024 * 1024

    fun isValidEntryName(name: String) = NativeCore.workspaceIsValidEntryName(name)
    fun isEditableText(file: File) = NativeCore.workspaceIsEditableText(file)

    fun visibleTree(root: File, expanded: Set<String>, mode: TreeMode = TreeMode.PROJECT,
                    sort: TreeSort = TreeSort.NAME): List<Entry> =
        NativeCore.workspaceVisibleTree(root, expanded,
            if (mode == TreeMode.PROJECT) 0 else 1, if (sort == TreeSort.NAME) 0 else 1)
            .asList().chunked(3).mapNotNull { row ->
                if (row.size != 3) null else row[1].toIntOrNull()?.let {
                    Entry(File(row[0]), it, row[2] == "1")
                }
            }

    fun allDirectories(root: File, mode: TreeMode = TreeMode.PROJECT, maxDirectories: Int = 2000): Set<String> =
        NativeCore.workspaceAllDirectories(root, if (mode == TreeMode.PROJECT) 0 else 1,
            maxDirectories.coerceAtLeast(0)).toSet()

    fun allTextFiles(root: File, limit: Int = 5000): List<File> =
        NativeCore.workspaceAllTextFiles(root, limit.coerceAtLeast(0)).map(::File)

    fun search(root: File, query: String, ignoreCase: Boolean = true, maxHits: Int = 300): List<SearchHit> =
        NativeCore.workspaceSearch(root, query, ignoreCase, maxHits.coerceAtLeast(0))
            .asList().chunked(3).mapNotNull { row ->
                if (row.size != 3) null else row[1].toIntOrNull()?.let {
                    SearchHit(File(row[0]), it, row[2])
                }
            }

    fun relativePath(root: File, file: File): String = NativeCore.workspaceRelativePath(root, file)

    fun visibleTree(root: File, expanded: Set<String>, showBuild: Boolean): List<Entry> =
        visibleTree(root, expanded, if (showBuild) TreeMode.ALL_FILES else TreeMode.PROJECT)
}
