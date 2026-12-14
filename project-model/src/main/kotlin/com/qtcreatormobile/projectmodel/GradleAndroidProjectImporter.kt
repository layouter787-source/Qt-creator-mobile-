package com.qtcreatormobile.projectmodel

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class GradleAndroidImportReport(
    val projectName: String,
    val applicationModule: String,
    val modules: Int,
    val dependencies: Int,
    val warnings: List<String>,
)

/** Static importer: project Gradle scripts and plugins are never executed. */
object GradleAndroidProjectImporter {
    private data class Module(
        val gradlePath: String, val id: String, val path: String, val directory: File,
        val script: String, val type: BuildModuleType, val namespace: String?, val minSdk: Int?,
    )

    private data class VersionCatalog(
        val versions: Map<String, String>,
        val plugins: Map<String, String>,
        val libraries: Map<String, String>,
    )

    private val coordinate = Regex("""^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9][A-Za-z0-9._-]*$""")

    fun importInto(directory: File): GradleAndroidImportReport {
        val root = directory.canonicalFile
        require(root.isDirectory) { "A pasta selecionada não existe." }
        require(!File(root, "qtcm.project.yaml").exists() && !File(root, BuildWorkspaceLoader.FILE_NAME).exists()) {
            "Esta pasta já contém um projeto QTCM. A configuração existente foi preservada."
        }
        val settingsFile = listOf("settings.gradle.kts", "settings.gradle")
            .map { File(root, it) }.firstOrNull { it.isFile }
            ?: throw ProjectModelException("Não encontrei settings.gradle ou settings.gradle.kts.")
        val settings = stripComments(settingsFile.readText())
        val catalog = loadVersionCatalog(root)
        val paths = Regex("""["'](:?[A-Za-z0-9_.:-]+)["']""")
            .findAll(settings.substringAfter("include", ""))
            .map { match -> match.groupValues[1].let { if (it.startsWith(":")) it else ":$it" } }
            .filter { it != ":" }.distinct().toList()
        if (paths.isEmpty()) throw ProjectModelException("O settings.gradle não declara módulos incluídos.")

        val modules = mutableListOf<Module>()
        paths.forEach { gradlePath ->
            val relative = gradlePath.removePrefix(":").replace(':', '/')
            val moduleDirectory = File(root, relative).canonicalFile
            if (!moduleDirectory.toPath().startsWith(root.toPath())) {
                throw ProjectModelException("O módulo $gradlePath sai da pasta do projeto.")
            }
            if (!moduleDirectory.isDirectory) throw ProjectModelException("Pasta do módulo não encontrada: $relative")
            val buildFile = listOf("build.gradle.kts", "build.gradle")
                .map { File(moduleDirectory, it) }.firstOrNull { it.isFile } ?: return@forEach
            val script = stripComments(buildFile.readText())
            if (Regex("""\b(sourceSets|productFlavors|externalNativeBuild|kapt|ksp|annotationProcessor)\b""").containsMatchIn(script)) {
                throw ProjectModelException("O módulo $gradlePath usa sourceSets, flavors, CMake ou geração de código não suportados.")
            }
            val plugins = Regex("""\bid\s*\(?\s*["']([^"']+)["']""")
                .findAll(script).map { it.groupValues[1] }.toMutableSet()
            val pluginAliases = Regex("""\balias\s*\(\s*libs\.plugins\.([A-Za-z0-9_.-]+)\s*\)""")
                .findAll(script).map { it.groupValues[1].replace('.', '-') }
            pluginAliases.forEach { alias ->
                plugins += catalog.plugins[alias]
                    ?: throw ProjectModelException("Plugin alias libs.plugins.$alias não encontrado em gradle/libs.versions.toml.")
            }
            val type = when {
                "com.android.application" in plugins -> BuildModuleType.ANDROID_APP
                "com.android.library" in plugins -> BuildModuleType.ANDROID_LIBRARY
                "java-library" in plugins || "org.jetbrains.kotlin.jvm" in plugins -> BuildModuleType.JAVA_LIBRARY
                else -> throw ProjectModelException("Plugin de módulo não suportado em $gradlePath.")
            }
            val namespace = if (type.isAndroid) {
                stringProperty(script, "namespace")
                    ?: manifestPackage(File(moduleDirectory, "src/main/AndroidManifest.xml"))
            } else null
            if (type.isAndroid && namespace.isNullOrBlank()) {
                throw ProjectModelException("O módulo $gradlePath precisa declarar namespace.")
            }
            val id = gradlePath.removePrefix(":").replace(':', '_').replace(Regex("[^A-Za-z0-9_-]"), "_")
            modules += Module(
                gradlePath, id, relative, moduleDirectory, script, type, namespace,
                if (type.isAndroid) intProperty(script, "minSdk") else null,
            )
        }

        val apps = modules.filter { it.type == BuildModuleType.ANDROID_APP }
        if (apps.size != 1) {
            throw ProjectModelException("O QBuild atual exige exatamente um módulo com com.android.application. Encontrados: " + apps.size)
        }
        val byPath = modules.associateBy { it.gradlePath }
        val converted = modules.map { module ->
            val dependencies = linkedMapOf<String, BuildDependency>()
            if (Regex("""\b(platform|enforcedPlatform)\s*\(""").containsMatchIn(module.script)) {
                throw ProjectModelException("BOM/platform dependencies precisam de versões fixas explícitas antes de importar.")
            }
            if (Regex("""\bconstraints\s*\{""").containsMatchIn(module.script)) {
                throw ProjectModelException("Blocos constraints do Gradle ainda não podem ser traduzidos para QBuild.")
            }
            val direct = Regex("""\b(api|implementation|compileOnly|runtimeOnly)\s*\(?\s*["']([^"']+)["']\s*\)?""")
            direct.findAll(module.script).forEach { match ->
                val configuration = match.groupValues[1]
                val notation = match.groupValues[2]
                val depScope = scope(configuration)
                val dependency = if (notation.startsWith(":")) {
                    val target = byPath[notation]
                        ?: throw ProjectModelException("Módulo " + module.gradlePath + " depende de um módulo não importado: $notation")
                    BuildDependency(BuildDependencyKind.PROJECT, target.id, depScope)
                } else {
                    if (!coordinate.matches(notation)) {
                        throw ProjectModelException("Dependência '$notation' em " + module.gradlePath + " não tem uma versão Maven fixa.")
                    }
                    BuildDependency(BuildDependencyKind.MAVEN, notation, depScope)
                }
                dependencies[dependency.kind.name + ":" + dependency.notation + ":" + dependency.scope.name] = dependency
            }
            val aliases = Regex("""\b(api|implementation|compileOnly|runtimeOnly)\s*\(?\s*libs\.([A-Za-z0-9_.-]+)\s*\)?""")
            aliases.findAll(module.script).forEach { match ->
                val alias = match.groupValues[2].replace('.', '-')
                val notation = catalog.libraries[alias]
                    ?: throw ProjectModelException("Dependência libs.$alias não resolvida no Version Catalog.")
                val dependency = BuildDependency(BuildDependencyKind.MAVEN, notation, scope(match.groupValues[1]))
                dependencies["MAVEN:" + notation + ":" + dependency.scope.name] = dependency
            }
            val projectPattern = Regex("""\b(api|implementation|compileOnly|runtimeOnly)\s*\(?\s*project\s*\(\s*["'](:[^"']+)["']\s*\)\s*\)?""")
            projectPattern.findAll(module.script).forEach { match ->
                val target = byPath[match.groupValues[2]]
                    ?: throw ProjectModelException("Dependência de projeto não importada: " + match.groupValues[2])
                val dependency = BuildDependency(BuildDependencyKind.PROJECT, target.id, scope(match.groupValues[1]))
                dependencies["PROJECT:" + target.id + ":" + dependency.scope.name] = dependency
            }
            val localFilesPattern = Regex("""\b(api|implementation|compileOnly|runtimeOnly)\s*\(?\s*files\s*\(\s*["']([^"']+\.(?:jar|aar))["']\s*\)\s*\)?""", RegexOption.IGNORE_CASE)
            localFilesPattern.findAll(module.script).forEach { match ->
                val local = File(module.directory, match.groupValues[2]).canonicalFile
                if (!local.toPath().startsWith(module.directory.canonicalFile.toPath()) || !local.isFile) {
                    throw ProjectModelException("Dependência JAR/AAR não encontrada ou fora do módulo: " + match.groupValues[2])
                }
                val relative = local.relativeTo(module.directory.canonicalFile).invariantSeparatorsPath
                val dependency = BuildDependency(BuildDependencyKind.FILE, relative, scope(match.groupValues[1]))
                dependencies["FILE:" + relative + ":" + dependency.scope.name] = dependency
            }
            val declarationCount = Regex("""\b(api|implementation|compileOnly|runtimeOnly)\s*\(""").findAll(module.script).count()
            val parsedCount = direct.findAll(module.script).count() +
                aliases.findAll(module.script).count() + projectPattern.findAll(module.script).count() +
                localFilesPattern.findAll(module.script).count()
            if (declarationCount > parsedCount) {
                throw ProjectModelException("O módulo " + module.gradlePath + " usa uma forma de dependência Gradle que o importador não reconhece. Usa coordenadas Maven, project() ou files() literais.")
            }
            BuildModule(module.id, module.path, module.type, module.namespace, module.minSdk, dependencies.values.toList())
        }

        val app = apps.single()
        val compileSdk = intProperty(app.script, "compileSdk")
            ?: throw ProjectModelException("O módulo app precisa declarar compileSdk como número inteiro.")
        if (compileSdk != AndroidSdkLevels.COMPILE_SDK) {
            throw ProjectModelException("O toolchain atual tem Platform API " + AndroidSdkLevels.COMPILE_SDK + ", mas o projeto pede compileSdk " + compileSdk + ".")
        }
        val minSdk = app.minSdk ?: throw ProjectModelException("O módulo app precisa declarar minSdk.")
        val targetSdk = intProperty(app.script, "targetSdk") ?: compileSdk
        if (minSdk < AndroidSdkLevels.MIN_API || minSdk > targetSdk || targetSdk > compileSdk) {
            throw ProjectModelException("Os valores minSdk/targetSdk não são compatíveis com o toolchain instalado.")
        }
        val appSources = sourceLanguages(app.directory)
        if (appSources.isEmpty()) throw ProjectModelException("Não encontrei fontes nas pastas convencionais src/main.")
        val packageName = stringProperty(app.script, "applicationId") ?: app.namespace
            ?: throw ProjectModelException("Não foi possível determinar applicationId/namespace.")
        if (!ProjectNames.isValidPackage(packageName)) throw ProjectModelException("applicationId/namespace inválido: $packageName")
        val projectName = Regex("""\brootProject\.name\s*=\s*["']([^"']+)["']""")
            .find(settings)?.groupValues?.get(1) ?: root.name
        val workspace = BuildWorkspace(BuildWorkspace.CURRENT_SCHEMA_VERSION, projectName, converted)
        workspace.validate()

        val model = ProjectModel(
            name = projectName,
            packageName = packageName,
            version = stringProperty(app.script, "versionName") ?: "1.0",
            languages = appSources.map { it.first }.distinct(),
            targets = listOf(
                Target(
                    id = "app", type = "android-app", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk,
                    sources = TargetSources(
                        c = appSources.filter { it.first == Language.C }.map { it.second },
                        cpp = appSources.filter { it.first == Language.CPP }.map { it.second },
                        java = appSources.filter { it.first == Language.JAVA }.map { it.second },
                        kotlin = appSources.filter { it.first == Language.KOTLIN }.map { it.second },
                    ),
                    entryPoint = if (appSources.any { it.first == Language.JAVA || it.first == Language.KOTLIN }) {
                        EntryPoint.KOTLIN_WRAPPER
                    } else EntryPoint.NATIVE_ACTIVITY,
                ),
            ),
        )
        model.validate()
        val manifest = File(app.directory, "src/main/AndroidManifest.xml")
        if (manifest.isFile) {
            val placeholderPattern = Regex("""\$""" + """\{([^}]+)}""")
            val placeholders = placeholderPattern.findAll(manifest.readText()).map { it.groupValues[1] }.distinct().toList()
            val unsupported = placeholders - setOf("applicationId", "packageName")
            if (unsupported.isNotEmpty()) throw ProjectModelException("Placeholders do manifesto não suportados: " + unsupported.joinToString())
        }

        BuildWorkspaceEditor.save(root, workspace)
        val modelFile = File(root, "qtcm.project.yaml")
        val temporary = File(root, ".qtcm.project.yaml.tmp")
        try {
            temporary.writeText(serialize(model), Charsets.UTF_8)
            try {
                Files.move(temporary.toPath(), modelFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(temporary.toPath(), modelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            ProjectModelLoader.loadFromFile(modelFile)
        } catch (error: Exception) {
            modelFile.delete()
            File(root, BuildWorkspaceLoader.FILE_NAME).delete()
            throw ProjectModelException("Falha ao gravar os manifestos QTCM: " + (error.message ?: error.javaClass.simpleName))
        } finally {
            temporary.delete()
        }
        return GradleAndroidImportReport(
            projectName, app.id, converted.size, converted.sumOf { it.dependencies.size },
            listOf(
                "Os scripts Gradle originais foram preservados, mas não são executados.",
                "A importação traduz apenas declarações estáticas reconhecidas para o QBuild.",
                "Flavors, sourceSets personalizados, plugins de geração, BOMs, versões dinâmicas e CMake não são suportados.",
            ),
        )
    }

    private fun sourceLanguages(directory: File): List<Pair<Language, String>> {
        val roots = listOf(
            Triple(Language.JAVA, "src/main/java", listOf("java")),
            Triple(Language.KOTLIN, "src/main/kotlin", listOf("kt")),
            Triple(Language.C, "src/main/c", listOf("c")),
            Triple(Language.CPP, "src/main/cpp", listOf("cpp", "cc", "cxx")),
        )
        return buildList {
            roots.forEach { (language, path, extensions) ->
                val folder = File(directory, path)
                if (!folder.isDirectory) return@forEach
                extensions.forEach { extension ->
                    val containsSources = folder.walkTopDown().any {
                        it.isFile && it.extension.equals(extension, ignoreCase = true)
                    }
                    if (containsSources) add(language to (path + "/**/*." + extension))
                }
            }
        }
    }

    private fun intProperty(script: String, key: String): Int? =
        Regex("\\b" + Regex.escape(key) + "(?:Version)?\\s*=?\\s*[\"']?(\\d+)")
            .find(script)?.groupValues?.get(1)?.toIntOrNull()

    private fun stringProperty(script: String, key: String): String? =
        Regex("\\b" + Regex.escape(key) + "\\s*=?\\s*[\"']([^\"']+)[\"']")
            .find(script)?.groupValues?.get(1)

    private fun manifestPackage(file: File): String? =
        if (!file.isFile) null else Regex("""<manifest\b[^>]*\bpackage\s*=\s*["']([^"']+)["']""")
            .find(file.readText())?.groupValues?.get(1)

    private fun loadVersionCatalog(root: File): VersionCatalog {
        val file = File(root, "gradle/libs.versions.toml")
        if (!file.isFile) return VersionCatalog(emptyMap(), emptyMap(), emptyMap())
        val versions = linkedMapOf<String, String>()
        val plugins = linkedMapOf<String, String>()
        val libraries = linkedMapOf<String, String>()
        var section = ""
        file.readLines().forEach { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.removePrefix("[").removeSuffix("]")
                return@forEach
            }
            val key = line.substringBefore('=', "").trim()
            val value = line.substringAfter('=', "").trim()
            if (key.isBlank()) return@forEach
            when (section) {
                "versions" -> {
                    Regex("""^["']([^"']+)["']$""").find(value)?.groupValues?.get(1)?.let { versions[key] = it }
                }
                "plugins" -> {
                    Regex("""\bid\s*=\s*["']([^"']+)["']""").find(value)
                        ?.groupValues?.get(1)?.let { plugins[key] = it }
                }
                "libraries" -> {
                    val module = Regex("""\bmodule\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.get(1)
                    val group = Regex("""\bgroup\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.get(1)
                    val artifact = Regex("""\bname\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.get(1)
                    val version = Regex("""\bversion\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.get(1)
                    val versionRef = Regex("""\bversion\.ref\s*=\s*["']([^"']+)["']""").find(value)?.groupValues?.get(1)
                    val coordinateBase = module ?: if (group != null && artifact != null) "$group:$artifact" else null
                    val selectedVersion = version ?: versionRef?.let { versions[it] }
                    if (coordinateBase != null && selectedVersion != null && coordinateBase.count { it == ':' } == 1) {
                        libraries[key] = "$coordinateBase:$selectedVersion"
                    }
                }
            }
        }
        return VersionCatalog(versions, plugins, libraries)
    }

    private fun scope(configuration: String): BuildDependencyScope = when (configuration) {
        "api" -> BuildDependencyScope.API
        "compileOnly" -> BuildDependencyScope.COMPILE_ONLY
        "runtimeOnly" -> BuildDependencyScope.RUNTIME_ONLY
        else -> BuildDependencyScope.IMPLEMENTATION
    }

    private fun stripComments(source: String): String =
        source.lineSequence().map { it.substringBefore("//") }.joinToString("\n")

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""

    private fun serialize(model: ProjectModel): String = buildString {
        appendLine("name: " + quote(model.name))
        appendLine("package: " + quote(model.packageName))
        appendLine("version: " + quote(model.version))
        appendLine("languages:")
        model.languages.forEach { appendLine("  - " + it.name.lowercase()) }
        appendLine("targets:")
        model.targets.forEach { target ->
            appendLine("  - id: " + quote(target.id))
            appendLine("    type: " + quote(target.type))
            appendLine("    minSdk: " + target.minSdk)
            appendLine("    targetSdk: " + target.targetSdk)
            appendLine("    compileSdk: " + target.compileSdk)
            appendLine("    sources:")
            target.sources.c.takeIf { it.isNotEmpty() }?.let { values ->
                appendLine("      c:")
                values.forEach { appendLine("        - " + quote(it)) }
            }
            target.sources.cpp.takeIf { it.isNotEmpty() }?.let { values ->
                appendLine("      cpp:")
                values.forEach { appendLine("        - " + quote(it)) }
            }
            target.sources.java.takeIf { it.isNotEmpty() }?.let { values ->
                appendLine("      java:")
                values.forEach { appendLine("        - " + quote(it)) }
            }
            target.sources.kotlin.takeIf { it.isNotEmpty() }?.let { values ->
                appendLine("      kotlin:")
                values.forEach { appendLine("        - " + quote(it)) }
            }
            appendLine("    entryPoint: " + quote(if (target.entryPoint == EntryPoint.NATIVE_ACTIVITY) "native-activity" else "kotlin-wrapper"))
        }
    }
}
