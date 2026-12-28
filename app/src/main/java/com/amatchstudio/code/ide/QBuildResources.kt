package com.amatchstudio.code.ide

import java.io.File
import java.util.zip.ZipFile

/** Peças do empacotamento que dependem das bibliotecas do projeto. */
internal object QBuildResources {
    /**
     * Escreve a classe `R` de uma biblioteca com os IDs finais da app. O `R.txt` do AAR diz que nomes o
     * código dela usa; os valores vêm do `R.java` que o AAPT2 gerou para a app inteira. Devolve null se
     * a biblioteca não tiver recursos.
     */
    fun writeLibraryR(appR: Map<String, Map<String, Field>>, packageName: String, symbols: File, outputRoot: File): File? {
        val wanted = symbols.takeIf(File::isFile)?.readLines().orEmpty().map { it.trim().split(' ') }.filter { it.size >= 3 }
        if (wanted.isEmpty()) return null
        val output = File(outputRoot, packageName.replace('.', '/') + "/R.java")
        output.parentFile?.mkdirs()
        output.writeText(buildString {
            appendLine("package $packageName;")
            appendLine("public final class R {")
            wanted.groupBy({ it[1] }, { it[2] }).forEach { (type, names) ->
                appendLine("  public static final class $type {")
                names.distinct().forEach { name ->
                    // Bibliotecas antigas declaram recursos que já ninguém traz; como no Gradle, ficam a zero.
                    val field = appR[type]?.get(name) ?: Field(if (type == "styleable" && '_' !in name) "int[]" else "int", if (type == "styleable" && '_' !in name) "{}" else "0")
                    appendLine("    public static final ${field.type} $name = ${field.value};")
                }
                appendLine("  }")
            }
            appendLine("}")
        })
        return output
    }

    data class Field(val type: String, val value: String)

    /** Lê o `R.java` do AAPT2 de uma passagem: as bibliotecas Android trazem milhares de recursos. */
    fun parseR(file: File): Map<String, Map<String, Field>> {
        val text = file.readText()
        val types = linkedMapOf<String, LinkedHashMap<String, Field>>()
        var fields = linkedMapOf<String, Field>()
        var at = text.indexOf(DECLARATION)
        while (at >= 0) {
            val start = at + DECLARATION.length
            val typeEnd = text.indexOf(' ', start)
            val kind = text.substring(start, typeEnd)
            var end = typeEnd + 1
            while (end < text.length && text[end].isJavaIdentifierPart()) end++
            val name = text.substring(typeEnd + 1, end)
            if (kind == "class") {
                fields = types.getOrPut(name) { linkedMapOf() }
            } else {
                val valueStart = text.indexOf('=', end) + 1
                end = text.indexOf(';', valueStart)
                fields[name] = Field(kind, text.substring(valueStart, end).trim())
            }
            at = text.indexOf(DECLARATION, end)
        }
        return types
    }

    private const val DECLARATION = "public static final "

    /** `META-INF/services` dos jars, juntando os que várias bibliotecas declaram (por exemplo as coroutines). */
    fun collectServices(jars: List<File>, outputRoot: File): Map<String, String> {
        val providers = sortedMapOf<String, LinkedHashSet<String>>()
        jars.filter(File::isFile).forEach { jar ->
            ZipFile(jar).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("META-INF/services/") }.forEach { entry ->
                    providers.getOrPut(entry.name) { linkedSetOf() } +=
                        zip.getInputStream(entry).bufferedReader().readLines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
                }
            }
        }
        outputRoot.deleteRecursively()
        return providers.mapValues { (name, lines) ->
            File(outputRoot, name.substringAfterLast('/')).apply { parentFile?.mkdirs(); writeText(lines.joinToString("\n", postfix = "\n")) }.absolutePath
        }
    }
}
