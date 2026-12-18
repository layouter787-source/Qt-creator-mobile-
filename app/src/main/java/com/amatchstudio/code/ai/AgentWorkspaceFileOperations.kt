package com.amatchstudio.code.ai

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Safe primitives for file-tree actions after the user has approved an agent proposal.
 * Symbolic links and trees containing protected credential files are rejected.
 */
internal object AgentWorkspaceFileOperations {

    fun validateTree(source: File, isSensitive: (File) -> Boolean) {
        if (!source.exists()) throw IllegalArgumentException("O caminho de origem não existe.")
        if (Files.isSymbolicLink(source.toPath())) throw SecurityException("Operações em links simbólicos não são permitidas.")
        if (isSensitive(source)) throw SecurityException("A operação inclui um caminho protegido.")
        if (source.isDirectory) {
            val children = source.listFiles() ?: throw IllegalStateException("Não foi possível listar a pasta de origem.")
            children.forEach { child -> validateTree(child, isSensitive) }
        } else if (!source.isFile) {
            throw IllegalArgumentException("A origem não é um ficheiro ou pasta normal.")
        }
    }

    fun copy(source: File, destination: File) {
        if (destination.exists()) throw IllegalArgumentException("O destino já existe.")
        if (source.isDirectory) {
            if (!destination.mkdirs()) throw IllegalStateException("Não foi possível criar a pasta de destino.")
            val children = source.listFiles() ?: throw IllegalStateException("Não foi possível ler a pasta de origem.")
            children.forEach { child -> copy(child, File(destination, child.name)) }
        } else {
            destination.parentFile?.mkdirs()
            Files.copy(source.toPath(), destination.toPath())
        }
    }

    fun move(source: File, destination: File) {
        if (destination.exists()) throw IllegalArgumentException("O destino já existe.")
        destination.parentFile?.mkdirs()
        try {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return
        } catch (_: Exception) {
            // Cross-volume paths (for example app-private storage to shared storage)
            // cannot be renamed atomically. Copy first, then delete the source only
            // after the complete destination tree has been created successfully.
        }

        var keepRecoveryCopy = false
        try {
            copy(source, destination)
            check(destination.exists()) { "O destino não foi criado." }
            // From this point on, destination is a complete recovery copy. Keep it
            // if deletion of the original partially succeeds or is denied.
            keepRecoveryCopy = true
            val sourceRemoved = runCatching { source.deleteRecursively() }.getOrDefault(false)
            if (!sourceRemoved) {
                throw IllegalStateException(
                    "A cópia completa foi criada em '$destination', mas não foi possível limpar a origem. " +
                        "A cópia foi mantida para evitar perda de dados."
                )
            }
            keepRecoveryCopy = false
        } catch (error: Exception) {
            if (!keepRecoveryCopy) destination.takeIf { it.exists() }?.deleteRecursively()
            throw error
        }
    }

    fun moveToTrash(source: File, trashRoot: File): File {
        if (!trashRoot.exists() && !trashRoot.mkdirs()) {
            throw IllegalStateException("Não foi possível preparar a área privada de recuperação.")
        }
        val backup = File(trashRoot, "${System.currentTimeMillis()}-${UUID.randomUUID()}-${source.name}")
        move(source, backup)
        return backup
    }
}
