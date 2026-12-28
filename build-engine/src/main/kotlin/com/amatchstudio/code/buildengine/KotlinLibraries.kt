package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.BuildDependency
import com.amatchstudio.code.projectmodel.BuildDependencyKind
import com.amatchstudio.code.projectmodel.KotlinVersions
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * As bibliotecas Kotlin/AndroidX que vêm dentro da app. É a ÚNICA lista: o build gera a partir dela o
 * repositório offline e, no aparelho, os imports de um projeto escolhem aqui as dependências.
 */
object KotlinLibraries {
    const val KOTLIN_VERSION = KotlinVersions.KOTLIN
    private const val COMPOSE_VERSION = KotlinVersions.COMPOSE
    private const val MATERIAL3_VERSION = KotlinVersions.MATERIAL3
    private const val ACTIVITY_VERSION = KotlinVersions.ACTIVITY
    private const val LIFECYCLE_VERSION = "2.11.1"
    private const val COROUTINES_VERSION = "1.11.0"

    data class Library(val importPrefix: String, val coordinate: MavenCoordinate)

    private fun library(importPrefix: String, notation: String): Library {
        val (group, artifact, version) = notation.split(':')
        return Library(importPrefix, MavenCoordinate(group, artifact, version))
    }

    val all: List<Library> = listOf(
        library("kotlin.", "org.jetbrains.kotlin:kotlin-stdlib:$KOTLIN_VERSION"),
        library("kotlinx.coroutines.", "org.jetbrains.kotlinx:kotlinx-coroutines-android:$COROUTINES_VERSION"),
        library("kotlinx.serialization.", "org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0"),
        library("androidx.core.", "androidx.core:core-ktx:1.20.0"),
        library("androidx.activity.", "androidx.activity:activity-compose:$ACTIVITY_VERSION"),
        library("androidx.compose.runtime.", "androidx.compose.runtime:runtime:$COMPOSE_VERSION"),
        library("androidx.compose.ui.", "androidx.compose.ui:ui:$COMPOSE_VERSION"),
        library("androidx.compose.ui.tooling.preview.", "androidx.compose.ui:ui-tooling-preview:$COMPOSE_VERSION"),
        library("androidx.compose.foundation.", "androidx.compose.foundation:foundation:$COMPOSE_VERSION"),
        library("androidx.compose.animation.", "androidx.compose.animation:animation:$COMPOSE_VERSION"),
        library("androidx.compose.material3.", "androidx.compose.material3:material3:$MATERIAL3_VERSION"),
        library("androidx.compose.material.icons.", "androidx.compose.material:material-icons-core:1.7.8"),
        library("androidx.lifecycle.", "androidx.lifecycle:lifecycle-viewmodel-compose:$LIFECYCLE_VERSION"),
        library("androidx.lifecycle.compose.", "androidx.lifecycle:lifecycle-runtime-compose:$LIFECYCLE_VERSION"),
        library("androidx.navigation.", "androidx.navigation:navigation-compose:2.10.2"),
    )

    private val IMPORT = Regex("""^\s*import\s+(?:static\s+)?([\w.]+)""", RegexOption.MULTILINE)

    /** As bibliotecas incluídas que estas fontes importam. Vazio num projeto só com a API do Android. */
    fun requiredBy(sources: Iterable<File>): List<BuildDependency> {
        val imports = sources.flatMap { file -> IMPORT.findAll(file.readText()).map { it.groupValues[1] } }.toSet()
        return all.filter { library -> library.importPrefix != "kotlin." && imports.any { it.startsWith(library.importPrefix) } }
            .map { BuildDependency(BuildDependencyKind.MAVEN, it.coordinate.run { "$group:$artifact:$version" }) }
    }

    /** Plugins do compilador, incluídos na distribuição oficial, que estas fontes precisam. */
    fun compilerPlugins(kotlinHome: File, sources: Iterable<File>): List<File> {
        val texts = sources.map(File::readText)
        return listOf(
            "androidx.compose" to "compose-compiler-plugin.jar",
            "kotlinx.serialization" to "kotlinx-serialization-compiler-plugin.jar",
            "kotlinx.parcelize" to "parcelize-compiler.jar",
        ).filter { (marker, _) -> texts.any { marker in it } }.map { (_, jar) -> File(kotlinHome, "lib/$jar") }
    }

    /** Jars da distribuição necessários ao compilar e ao executar um projeto Kotlin. */
    fun runtime(kotlinHome: File, sources: Iterable<File>): List<File> = buildList {
        add(File(kotlinHome, "lib/kotlin-stdlib.jar"))
        if (sources.any { "kotlinx.parcelize" in it.readText() }) add(File(kotlinHome, "lib/parcelize-runtime.jar"))
    }.filter(File::isFile)
}

/** Repositório Maven incluído na app: ficheiros no layout normal e a lista das versões escolhidas. */
class OfflineMavenRepository(val directory: File) {
    /** `grupo:artefacto` → versão, para um projeto usar o mesmo conjunto coerente que foi testado. */
    val versions: Map<String, String> = File(directory, VERSIONS_FILE).takeIf(File::isFile)?.readLines().orEmpty()
        .map { it.split(':') }.filter { it.size == 3 }.associate { (group, artifact, version) -> "$group:$artifact" to version }

    /**
     * O DEX já convertido deste jar, se veio na app. Foi gerado para a API 26, a mínima dos projetos,
     * e por isso serve em qualquer projeto. O nome é o conteúdo do jar: nunca se usa um DEX trocado.
     */
    fun dexFor(jar: File): File? = File(directory, "$DEX_DIRECTORY/${sha256Of(jar)}.dex").takeIf(File::isFile)

    fun find(path: String): File? = File(directory, path).takeIf { it.isFile && it.length() > 0L }

    companion object {
        const val VERSIONS_FILE = "versions.txt"
        const val DEX_DIRECTORY = "dex"
    }
}

internal fun sha256Of(file: File): String = MessageDigest.getInstance("SHA-256").let { digest ->
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Corre no build da app (tarefa `bundleKotlinToolchain`): `<saída dos assets> <cache> <sha256 do compilador> <android.jar>`,
 * com o R8 no classpath.
 * Usa o mesmo resolvedor que o aparelho, por isso o que aqui se resolve também se resolve lá sem rede.
 */
object KotlinBundleGenerator {
    @JvmStatic
    fun main(args: Array<String>) {
        val root = File(args[0], BundledKotlin.ASSET_ROOT)
        val cache = File(args[1]).apply { mkdirs() }
        root.deleteRecursively()

        val compiler = File(cache, "kotlin-compiler-${KotlinLibraries.KOTLIN_VERSION}.zip")
        val url = "https://github.com/JetBrains/kotlin/releases/download/v${KotlinLibraries.KOTLIN_VERSION}/${compiler.name}"
        if (!compiler.isFile) HttpDownloader().download(url, compiler) { }
        val actual = sha256Of(compiler)
        if (actual != args[2]) {
            compiler.delete()
            throw BuildEngineException("SHA-256 inválido para ${compiler.name}: $actual")
        }
        compiler.copyTo(File(args[0], BundledKotlin.archivePath()), overwrite = true)

        val resolver = MavenDependencyResolver(File(cache, "maven"))
        val result = resolver.resolve(KotlinLibraries.all.map { MavenDependencyRequest(it.coordinate) })
        val repository = File(root, BundledKotlin.REPOSITORY)
        (result.artifacts.map { it.file } + resolver.usedPoms()).forEach { file ->
            file.copyTo(File(repository, file.relativeTo(File(cache, "maven")).path), overwrite = true)
        }
        File(repository, OfflineMavenRepository.VERSIONS_FILE).writeText(
            result.selectedVersions.entries.sortedBy { it.key }.joinToString("\n", postfix = "\n") { "${it.key}:${it.value}" },
        )
        convertToDex(
            result.artifacts.map { it.file }, compiler, File(args[3]), File(cache, "dex-work"),
            File(repository, OfflineMavenRepository.DEX_DIRECTORY),
        )
        val sums = root.walkTopDown().filter(File::isFile).sortedBy { it.path }.joinToString("") { file ->
            "${sha256Of(file)}  ${file.length()}  ${file.relativeTo(File(args[0])).invariantSeparatorsPath}\n"
        }
        File(args[0], BundledKotlin.CHECKSUMS).writeText(sums)
        println("Kotlin ${KotlinLibraries.KOTLIN_VERSION}: ${result.artifacts.size} bibliotecas incluídas.")
    }

    /**
     * Converte cada biblioteca para DEX no computador de build: no telemóvel levaria minutos na primeira
     * compilação. Com a API 26 como mínimo, o D8 não precisa das outras bibliotecas para converter uma.
     */
    private fun convertToDex(artifacts: List<File>, compiler: File, androidJar: File, work: File, output: File) {
        work.deleteRecursively()
        val fromCompiler = File(work, "compiler").apply { mkdirs() }
        val jars = artifacts.flatMap { file ->
            if (file.extension == "jar") listOf(file)
            else AarArtifactExtractor.extract(file, File(work, "aar/${file.name}")).classJars
        } + ZipFile(compiler).use { zip ->
            listOf("kotlin-stdlib.jar", "parcelize-runtime.jar").map { name ->
                File(fromCompiler, name).also { target ->
                    zip.getInputStream(zip.getEntry("kotlinc/lib/$name")).use { input -> target.outputStream().use(input::copyTo) }
                }
            }
        }
        val withClasses = jars.filter { jar -> ZipFile(jar).use { zip -> zip.entries().asSequence().any { it.name.endsWith(".class") } } }
        val d8 = Class.forName("com.android.tools.r8.D8").getMethod("main", Array<String>::class.java)
        output.mkdirs()
        withClasses.associateBy(::sha256Of).entries.toList().parallelStream().forEach { (hash, jar) ->
            val directory = File(work, "dex/$hash").apply { mkdirs() }
            d8.invoke(null, arrayOf("--release", "--min-api", "26", "--lib", androidJar.path, "--output", directory.path, jar.path))
            val dex = directory.listFiles().orEmpty()
            if (dex.size != 1) throw BuildEngineException("${jar.name} gerou ${dex.size} ficheiros DEX; esperava-se um.")
            dex.single().copyTo(File(output, "$hash.dex"), overwrite = true)
        }
        work.deleteRecursively()
    }
}
