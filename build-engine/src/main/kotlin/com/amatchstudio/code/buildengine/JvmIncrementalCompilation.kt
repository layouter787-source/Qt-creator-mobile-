package com.amatchstudio.code.buildengine

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

internal data class JvmIncrementalState(
    val configurationFingerprint: String,
    val sourceFingerprints: Map<String, String>,
    val dependencies: Map<String, Set<String>>,
    val outputsBySource: Map<String, List<String>>,
    val outputRootBySource: Map<String, String>,
)

internal data class JvmIncrementalPlan(
    val state: JvmIncrementalState?,
    val dirtySources: Set<String>,
    val removedSources: Set<String>,
    val fullRebuild: Boolean,
    val invalidationReason: String?,
)

/** Persisted source ownership and dependency edges for a QBuild JVM module. */
internal class JvmIncrementalStateStore(outputRoot: File, moduleId: String) {
    private val moduleClassesRoot = File(outputRoot, moduleId).canonicalFile.resolve("classes").canonicalFile
    private val stateFile = File(
        File(outputRoot, ".qbuild-cache"),
        "jvm-${sha256(moduleId).take(32)}.state",
    )

    init {
        require(Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$").matches(moduleId)) {
            "ID de módulo inválido para estado incremental: $moduleId"
        }
    }

    private fun isOwnedClassOutput(path: String): Boolean {
        val output = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
        val root = moduleClassesRoot.toPath()
        val candidate = output.toPath()
        return candidate != root && candidate.startsWith(root) && output.extension == "class"
    }

    private fun isOwnedOutputRoot(path: String): Boolean {
        val directory = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
        val root = moduleClassesRoot.toPath()
        val candidate = directory.toPath()
        return candidate != root && candidate.startsWith(root)
    }

    fun read(): JvmIncrementalState? {
        if (!stateFile.isFile) return null
        return runCatching {
            val lines = stateFile.readLines()
            require(lines.firstOrNull() == HEADER)
            var configuration = ""
            val fingerprints = linkedMapOf<String, String>()
            val dependencies = linkedMapOf<String, MutableSet<String>>()
            val outputs = linkedMapOf<String, MutableList<String>>()
            val outputRoots = linkedMapOf<String, String>()
            lines.drop(1).forEach { line ->
                val fields = line.split('\t')
                when (fields.firstOrNull()) {
                    "C" -> configuration = decode(fields[1])
                    "S" -> fingerprints[decode(fields[1])] = fields[2]
                    "D" -> dependencies.getOrPut(decode(fields[1]), ::linkedSetOf).add(decode(fields[2]))
                    "O" -> {
                        require(fields.size == 3) { "Registo de saída inválido." }
                        val output = decode(fields[2])
                        require(isOwnedClassOutput(output)) { "Estado incremental contém saída fora do módulo." }
                        outputs.getOrPut(decode(fields[1]), ::mutableListOf).add(File(output).canonicalPath)
                    }
                    "R" -> {
                        require(fields.size == 3) { "Registo de diretório inválido." }
                        val outputRoot = decode(fields[2])
                        require(isOwnedOutputRoot(outputRoot)) { "Estado incremental contém diretório fora do módulo." }
                        outputRoots[decode(fields[1])] = File(outputRoot).canonicalPath
                    }
                }
            }
            require(configuration.isNotBlank())
            JvmIncrementalState(configuration, fingerprints, dependencies, outputs, outputRoots)
        }.getOrNull()
    }

    fun write(state: JvmIncrementalState) {
        state.outputsBySource.values.flatten().forEach { output ->
            require(isOwnedClassOutput(output)) { "Recusada gravação de saída incremental fora do módulo: $output" }
        }
        state.outputRootBySource.values.forEach { outputRoot ->
            require(isOwnedOutputRoot(outputRoot)) { "Recusada gravação de diretório incremental fora do módulo: $outputRoot" }
        }
        stateFile.parentFile?.mkdirs()
        val body = buildString {
            append(HEADER).append('\n')
            append("C\t").append(encode(state.configurationFingerprint)).append('\n')
            state.sourceFingerprints.toSortedMap().forEach { (source, fingerprint) ->
                append("S\t").append(encode(source)).append('\t').append(fingerprint).append('\n')
            }
            state.dependencies.toSortedMap().forEach { (source, dependencies) ->
                dependencies.sorted().forEach { dependency ->
                    append("D\t").append(encode(source)).append('\t').append(encode(dependency)).append('\n')
                }
            }
            state.outputsBySource.toSortedMap().forEach { (source, outputs) ->
                outputs.distinct().sorted().forEach { output ->
                    append("O\t").append(encode(source)).append('\t').append(encode(output)).append('\n')
                }
            }
            state.outputRootBySource.toSortedMap().forEach { (source, root) ->
                append("R\t").append(encode(source)).append('\t').append(encode(root)).append('\n')
            }
        }
        val temporary = File(stateFile.parentFile, stateFile.name + ".tmp")
        temporary.writeText(body)
        try {
            Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun encode(value: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun decode(value: String): String = String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)

    companion object {
        private const val HEADER = "AMATCH-JVM-STATE-1"
    }
}

internal object JvmSourceDependencyGraph {
    fun fingerprints(sources: List<File>): Map<String, String> = sources.associate { source ->
        source.canonicalPath to source.sha256()
    }

    /** Conservative source-level edges; a changed declaration invalidates its in-module users. */
    fun index(sources: List<File>): Map<String, Set<String>> {
        val indexed = sources.map { source ->
            if (source.name == "R.java") {
                // Gerado pelo AAPT2: milhares de constantes que não usam nada do projeto.
                val packageName = source.useLines { lines -> lines.firstNotNullOfOrNull { PACKAGE.find(it) } }?.groupValues?.get(1).orEmpty()
                return@map SourceSymbols(source.canonicalPath, packageName, emptyList(), emptySet(), emptySet(), setOf("R"))
            }
            val text = stripCommentsAndLiterals(source.readText())
            val packageName = PACKAGE.find(text)?.groupValues?.get(1).orEmpty()
            val imports = IMPORT.findAll(text).map { it.groupValues[1] }.toList()
            val tokens = IDENTIFIER.findAll(text).map { it.value }.toSet()
            val qualifiedReferences = QUALIFIED_IDENTIFIER.findAll(text).map { it.value }.toSet()
            val declarations = buildSet {
                TYPE_DECLARATION.findAll(text).forEach { add(it.groupValues[1]) }
                if (source.extension == "kt") {
                    KOTLIN_TOP_LEVEL_DECLARATION.findAll(text).forEach { add(it.groupValues[1]) }
                }
            }
            SourceSymbols(source.canonicalPath, packageName, imports, tokens, qualifiedReferences, declarations)
        }
        val symbolsByFqName = indexed.flatMap { item ->
            item.declarations.map { symbol -> (item.packageName.takeIf(String::isNotBlank)?.plus(".") ?: "") + symbol to item.path }
        }.groupBy({ it.first }, { it.second })
        val sourcesByPackage = indexed.groupBy { it.packageName }

        return indexed.associate { consumer ->
            val dependencies = linkedSetOf<String>()
            consumer.imports.forEach { import ->
                val normalized = import.removePrefix("static ").removeSuffix(".*")
                symbolsByFqName[normalized].orEmpty().filterTo(dependencies) { it != consumer.path }
                // Member imports name their declaring type immediately before the member.
                val owner = normalized.substringBeforeLast('.', missingDelimiterValue = "")
                symbolsByFqName[owner].orEmpty().filterTo(dependencies) { it != consumer.path }
                if (import.endsWith(".*")) {
                    val importedPackage = normalized
                    sourcesByPackage[importedPackage].orEmpty().map { it.path }
                        .filterTo(dependencies) { it != consumer.path }
                }
            }
            consumer.qualifiedReferences.forEach { reference ->
                val parts = reference.split('.')
                for (end in parts.size downTo 1) {
                    symbolsByFqName[parts.take(end).joinToString(".")].orEmpty()
                        .filterTo(dependencies) { it != consumer.path }
                }
            }
            sourcesByPackage[consumer.packageName].orEmpty().forEach { candidate ->
                if (candidate.path != consumer.path && candidate.declarations.any(consumer.tokens::contains)) {
                    dependencies += candidate.path
                }
            }
            consumer to dependencies
        }.mapKeys { it.key.path }.mapValues { it.value.toSet() }
    }

    private data class SourceSymbols(
        val path: String,
        val packageName: String,
        val imports: List<String>,
        val tokens: Set<String>,
        val qualifiedReferences: Set<String>,
        val declarations: Set<String>,
    )

    private fun stripCommentsAndLiterals(text: String): String {
        val output = StringBuilder(text.length)
        var index = 0
        var blockDepth = 0
        var mode = Mode.CODE
        while (index < text.length) {
            val current = text[index]
            val next = text.getOrNull(index + 1)
            val triple = current == '"' && text.startsWith("\"\"\"", index)
            when (mode) {
                Mode.CODE -> when {
                    current == '/' && next == '/' -> { output.append("  "); index += 2; mode = Mode.LINE_COMMENT; continue }
                    current == '/' && next == '*' -> { output.append("  "); index += 2; blockDepth = 1; mode = Mode.BLOCK_COMMENT; continue }
                    triple -> { output.append("   "); index += 3; mode = Mode.TRIPLE_STRING; continue }
                    current == '"' -> { output.append(' '); index++; mode = Mode.STRING; continue }
                    current == '\'' -> { output.append(' '); index++; mode = Mode.CHAR; continue }
                    else -> output.append(current)
                }
                Mode.LINE_COMMENT -> {
                    if (current == '\n') { output.append('\n'); mode = Mode.CODE } else output.append(' ')
                }
                Mode.BLOCK_COMMENT -> {
                    if (current == '/' && next == '*') { output.append("  "); index += 2; blockDepth++; continue }
                    if (current == '*' && next == '/') {
                        output.append("  "); index += 2; blockDepth--; if (blockDepth == 0) mode = Mode.CODE; continue
                    }
                    output.append(if (current == '\n') '\n' else ' ')
                }
                Mode.STRING, Mode.CHAR -> {
                    if (current == '\\') { output.append("  "); index += 2; continue }
                    if ((mode == Mode.STRING && current == '"') || (mode == Mode.CHAR && current == '\'')) mode = Mode.CODE
                    output.append(if (current == '\n') '\n' else ' ')
                }
                Mode.TRIPLE_STRING -> {
                    if (triple) { output.append("   "); index += 3; mode = Mode.CODE; continue }
                    output.append(if (current == '\n') '\n' else ' ')
                }
            }
            index++
        }
        return output.toString()
    }

    private enum class Mode { CODE, LINE_COMMENT, BLOCK_COMMENT, STRING, CHAR, TRIPLE_STRING }
    private val PACKAGE = Regex("(?m)^\\s*package\\s+([A-Za-z_][A-Za-z0-9_.]*)")
    private val IMPORT = Regex("(?m)^\\s*import\\s+((?:static\\s+)?[A-Za-z_][A-Za-z0-9_.*]*)")
    private val TYPE_DECLARATION = Regex("\\b(?:class|interface|enum|record|object|typealias)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val KOTLIN_TOP_LEVEL_DECLARATION = Regex("\\b(?:fun|val|var)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val IDENTIFIER = Regex("[A-Za-z_$][A-Za-z0-9_$]*")
    private val QUALIFIED_IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+")
}

/** Reads class ownership from SourceFile attributes, with a filename fallback for test runners. */
internal object JvmClassOutputOwnership {
    fun map(outputDirectory: File, sources: List<File>): Map<String, List<File>> {
        if (!outputDirectory.isDirectory) return emptyMap()
        val candidates = sources.groupBy { it.name }
        val byBaseName = sources.groupBy { it.nameWithoutExtension }
        val result = linkedMapOf<String, MutableList<File>>()
        outputDirectory.walkTopDown().filter { it.isFile && it.extension == "class" }.forEach { classFile ->
            val metadata = runCatching { readMetadata(classFile) }.getOrNull()
            val exact = metadata?.sourceFile?.let(candidates::get).orEmpty()
            val packageName = metadata?.internalName?.substringBeforeLast('/', "")?.replace('/', '.')
            val resolved = exact.filter { source ->
                packageName == null || source.packageName() == packageName
            }.ifEmpty {
                val typeBase = metadata?.internalName?.substringAfterLast('/')?.substringBefore('$')
                    ?: classFile.nameWithoutExtension.substringBefore('$')
                byBaseName[typeBase].orEmpty()
            }
            resolved.forEach { source -> result.getOrPut(source.canonicalPath, ::mutableListOf).add(classFile.canonicalFile) }
        }
        return result.mapValues { (_, files) -> files.distinctBy(File::getCanonicalPath) }
    }

    private data class ClassMetadata(val internalName: String, val sourceFile: String?)

    private fun readMetadata(file: File): ClassMetadata = DataInputStream(file.inputStream().buffered()).use { input ->
        require(input.readInt() == 0xCAFEBABE.toInt())
        input.readUnsignedShort()
        input.readUnsignedShort()
        val count = input.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count)
        val classNameIndexes = IntArray(count)
        var index = 1
        while (index < count) {
            when (val tag = input.readUnsignedByte()) {
                1 -> utf8[index] = input.readUTF()
                3, 4 -> input.skipBytes(4)
                5, 6 -> { input.skipBytes(8); index++ }
                7 -> classNameIndexes[index] = input.readUnsignedShort()
                8, 16, 19, 20 -> input.skipBytes(2)
                9, 10, 11, 12, 17, 18 -> input.skipBytes(4)
                15 -> input.skipBytes(3)
                else -> throw IOException("Unknown class-file constant pool tag $tag")
            }
            index++
        }
        input.readUnsignedShort()
        val thisClassIndex = input.readUnsignedShort()
        input.readUnsignedShort()
        val internalName = utf8[classNameIndexes[thisClassIndex]] ?: error("Missing class name")
        repeat(input.readUnsignedShort()) { input.readUnsignedShort() }
        skipMembers(input)
        skipMembers(input)
        var sourceFile: String? = null
        repeat(input.readUnsignedShort()) {
            val name = utf8[input.readUnsignedShort()]
            val length = input.readInt()
            if (name == "SourceFile" && length == 2) sourceFile = utf8[input.readUnsignedShort()]
            else input.skipFully(length)
        }
        ClassMetadata(internalName, sourceFile)
    }

    private fun skipMembers(input: DataInputStream) {
        repeat(input.readUnsignedShort()) {
            input.skipBytes(6)
            repeat(input.readUnsignedShort()) {
                input.readUnsignedShort()
                input.skipFully(input.readInt())
            }
        }
    }

    private fun DataInputStream.skipFully(length: Int) {
        var remaining = length
        while (remaining > 0) {
            val skipped = skipBytes(remaining)
            if (skipped <= 0) throw IOException("Unexpected end of class file")
            remaining -= skipped
        }
    }

    private fun File.packageName(): String {
        val text = runCatching { readText() }.getOrDefault("")
        return Regex("(?m)^\\s*package\\s+([A-Za-z_][A-Za-z0-9_.]*)").find(text)?.groupValues?.get(1).orEmpty()
    }
}

/** Backs up only invalidated class files so a failed compile restores the last good outputs. */
internal class JvmOutputTransaction(private val outputRoot: File) {
    private val backupRoot = File(outputRoot, ".qbuild-cache/txn-${System.nanoTime()}")
    private val moved = mutableListOf<Pair<File, File>>()
    private val movedDirectories = mutableListOf<Pair<File, File>>()
    private val createdFiles = mutableListOf<File>()
    private val createdDirectories = mutableListOf<File>()

    fun backup(files: List<File>) {
        files.distinctBy { it.canonicalPath }.filter(File::isFile).forEachIndexed { index, file ->
            val backup = File(backupRoot, "$index-${sha256(file.canonicalPath).take(12)}-${file.name}")
            backup.parentFile?.mkdirs()
            Files.move(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            moved += file to backup
        }
    }

    fun replaceDirectory(directory: File) {
        if (!directory.exists()) {
            directory.mkdirs()
            createdDirectories += directory
            return
        }
        val backup = File(backupRoot, "dir-${movedDirectories.size}-${sha256(directory.canonicalPath).take(12)}")
        backup.parentFile?.mkdirs()
        Files.move(directory.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
        movedDirectories += directory to backup
        directory.mkdirs()
    }

    fun removeDirectory(directory: File) {
        if (!directory.exists()) return
        val backup = File(backupRoot, "removed-${movedDirectories.size}-${sha256(directory.canonicalPath).take(12)}")
        backup.parentFile?.mkdirs()
        Files.move(directory.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
        movedDirectories += directory to backup
    }

    fun trackCreatedFile(file: File) {
        createdFiles += file
    }

    fun trackCreatedDirectory(directory: File) {
        createdDirectories += directory
    }

    fun restore() {
        createdFiles.distinctBy { it.absolutePath }.forEach(File::delete)
        createdDirectories.distinctBy { it.absolutePath }.asReversed().forEach(File::deleteRecursively)
        movedDirectories.asReversed().forEach { (original, backup) ->
            original.deleteRecursively()
            if (backup.exists()) Files.move(backup.toPath(), original.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        moved.asReversed().forEach { (original, backup) ->
            original.parentFile?.mkdirs()
            if (backup.isFile) Files.move(backup.toPath(), original.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        backupRoot.deleteRecursively()
    }

    fun commit() {
        backupRoot.deleteRecursively()
    }
}

internal fun File.sha256(): String = inputStream().buffered().use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().toHex()
}

internal fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).toHex()

private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
