package com.amatchstudio.code.ide

import com.amatchstudio.code.buildengine.BuildEngineException
import java.io.File
import java.util.zip.ZipFile

/** Peças do empacotamento que dependem das bibliotecas do projeto. */
internal object QBuildResources {
    private val TYPE_BLOCK = Regex("""public static final class (\w+) \{(.*?)\n  \}""", RegexOption.DOT_MATCHES_ALL)
    private val FIELD = Regex("""public static final (int(?:\[\])?) (\w+)\s*=\s*([^;]+);""")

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
                    val field = appR[type]?.get(name) ?: throw BuildEngineException("Recurso $type/$name de $packageName não está na app.")
                    appendLine("    public static final ${field.type} $name = ${field.value};")
                }
                appendLine("  }")
            }
            appendLine("}")
        })
        return output
    }

    data class Field(val type: String, val value: String)

    fun parseR(file: File): Map<String, Map<String, Field>> = TYPE_BLOCK.findAll(file.readText()).associate { block ->
        block.groupValues[1] to FIELD.findAll(block.groupValues[2]).associate { it.groupValues[2] to Field(it.groupValues[1], it.groupValues[3]) }
    }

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
