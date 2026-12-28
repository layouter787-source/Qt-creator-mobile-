package com.amatchstudio.code.buildengine

import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import org.w3c.dom.Element

data class MavenRepository(val id: String, val baseUrl: String) {
    init {
        require(id.isNotBlank())
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://"))
    }
    val normalizedBaseUrl: String get() = baseUrl.trimEnd('/')
}

data class MavenDependencyRequest(
    val coordinate: MavenCoordinate,
    val extension: String = "auto",
    val classifier: String? = null,
    val exclusions: Set<String> = emptySet(),
    /** compile, runtime ou provided (compileOnly). */
    val scope: String = "compile",
)

data class MavenResolvedArtifact(
    val coordinate: MavenCoordinate,
    val extension: String,
    val file: File,
    val depth: Int,
    val requestedBy: String?,
    val scope: String,
)

data class MavenVersionConflict(
    val group: String,
    val artifact: String,
    val selectedVersion: String,
    val ignoredVersion: String,
)

data class MavenResolutionResult(
    val artifacts: List<MavenResolvedArtifact>,
    val conflicts: List<MavenVersionConflict>,
    /** `grupo:artefacto` → versão usada. */
    val selectedVersions: Map<String, String> = emptyMap(),
)

private data class PomDependency(
    val coordinate: MavenCoordinate,
    val type: String,
    val classifier: String?,
    val scope: String,
    val exclusions: Set<String>,
)

private data class PomModel(
    val coordinate: MavenCoordinate,
    val packaging: String,
    val properties: Map<String, String>,
    val managedVersions: Map<String, String>,
    val dependencies: List<PomDependency>,
)

/**
 * Resolvedor Maven leve para QBuild. Não executa Gradle nem scripts de terceiros.
 * Como no Gradle, quando várias versões são pedidas vence a mais alta.
 */
class MavenDependencyResolver(
    private val cacheDirectory: File,
    private val downloader: Downloader = HttpDownloader(),
    private val repositories: List<MavenRepository> = defaultRepositories(),
    private val maxPomBytes: Int = 5 * 1024 * 1024,
    private val offline: OfflineMavenRepository? = null,
) {
    private data class Pending(
        val coordinate: MavenCoordinate,
        val extension: String,
        val classifier: String?,
        val depth: Int,
        val requestedBy: String?,
        val exclusions: Set<String>,
        val scope: String,
    )

    /** O que, além dos pedidos, decide o resultado: repositórios e bibliotecas incluídas na app. */
    internal val identity: String get() = repositories.toString() + offline?.let { it.directory.path + it.versions }.orEmpty()

    private val pomCache = mutableMapOf<MavenCoordinate, PomModel>()

    fun resolve(roots: List<MavenDependencyRequest>): MavenResolutionResult {
        require(roots.isNotEmpty()) { "Declare pelo menos uma dependência Maven." }
        require(repositories.isNotEmpty()) { "Configure pelo menos um repositório Maven." }
        cacheDirectory.mkdirs()
        pomCache.clear()
        roots.forEach { root ->
            validateCoordinate(root.coordinate)
            validateExtension(root.extension, true)
            validateScope(root.scope)
        }

        // As versões incluídas na app são um conjunto coerente. Só não se impõem quando o projeto pede
        // de propósito uma versão mais antiga de alguma delas.
        val bundled = offline?.versions.orEmpty()
        val versions = HashMap<String, String>()
        if (roots.none { root -> bundled[root.coordinate.key]?.let { compareVersions(root.coordinate.version, it) < 0 } == true }) {
            versions.putAll(bundled)
        }
        val conflicts = LinkedHashSet<MavenVersionConflict>()
        // Cada volta percorre o grafo com as versões conhecidas; subir uma versão pode mudar o grafo.
        repeat(MAX_ROUNDS) {
            walk(roots, versions, conflicts)?.let { all ->
                // Numa biblioteca multiplataforma a variante Android substitui a de JVM: têm as mesmas classes.
                val nodes = all.filterKeys { !it.endsWith("-jvm") || it.removeSuffix("jvm") + "android" !in all }
                val artifacts = nodes.values.mapNotNull(::artifact)
                val selected = nodes.values.associate { it.coordinate.key to it.coordinate.version }
                return MavenResolutionResult(
                    artifacts,
                    conflicts.filter { selected[it.group + ":" + it.artifact] != it.ignoredVersion }
                        .map { it.copy(selectedVersion = selected[it.group + ":" + it.artifact] ?: it.selectedVersion) }.distinct(),
                    selected,
                )
            }
        }
        throw BuildEngineException("As versões das dependências Maven não estabilizam.")
    }

    /** Percorre o grafo em largura. Devolve null se encontrou uma versão mais alta, já guardada em [versions]. */
    private fun walk(
        roots: List<MavenDependencyRequest>,
        versions: MutableMap<String, String>,
        conflicts: MutableSet<MavenVersionConflict>,
    ): Map<String, Pending>? {
        val queue = ArrayDeque<Pending>()
        roots.forEach { queue.addLast(Pending(it.coordinate, it.extension, it.classifier, 0, null, it.exclusions, it.scope)) }
        val nodes = LinkedHashMap<String, Pending>()
        while (queue.isNotEmpty()) {
            val requested = queue.removeFirst()
            val key = requested.coordinate.key
            if (key in requested.exclusions) continue
            val known = versions[key]
            if (known == null) {
                versions[key] = requested.coordinate.version
            } else if (known != requested.coordinate.version) {
                val higher = compareVersions(requested.coordinate.version, known) > 0
                val (selected, ignored) = if (higher) requested.coordinate.version to known else known to requested.coordinate.version
                conflicts += MavenVersionConflict(requested.coordinate.group, requested.coordinate.artifact, selected, ignored)
                if (higher) {
                    versions[key] = selected
                    return null
                }
            }
            val pending = requested.copy(coordinate = requested.coordinate.copy(version = versions.getValue(key)))
            val previous = nodes[key]
            // Quem foi visto só para execução volta a ser percorrido se alguém o quiser também para compilar.
            if (previous != null && SCOPE_ORDER.indexOf(previous.scope) >= SCOPE_ORDER.indexOf(pending.scope)) continue
            nodes[key] = previous?.copy(scope = pending.scope) ?: pending
            if (pending.scope == "provided") continue
            val model = loadPom(pending.coordinate, linkedSetOf())
            if (pending.coordinate.group.startsWith("androidx.") && align(model, versions, nodes.keys)) return null
            model.dependencies.forEach { dependency ->
                if (dependency.coordinate.key !in pending.exclusions) {
                    queue.addLast(
                        Pending(
                            dependency.coordinate, dependency.type, dependency.classifier, pending.depth + 1,
                            pending.coordinate.toString(), pending.exclusions + dependency.exclusions,
                            if (pending.scope == "runtime") "runtime" else dependency.scope,
                        ),
                    )
                }
            }
        }
        return nodes
    }

    /**
     * A AndroidX publica em `dependencyManagement` as versões que os artefactos irmãos têm de ter (por
     * exemplo `activity` e `activity-ktx`, que trocaram classes entre si). Devolve true se mudou a versão
     * de algo que já tinha sido percorrido.
     */
    private fun align(model: PomModel, versions: MutableMap<String, String>, visited: Set<String>): Boolean {
        var changed = false
        model.managedVersions.forEach { (key, version) ->
            val current = versions[key]
            if (current == null || compareVersions(version, current) > 0) {
                versions[key] = version
                changed = changed || key in visited
            }
        }
        return changed
    }

    private fun artifact(node: Pending): MavenResolvedArtifact? {
        val packaging = loadPom(node.coordinate, linkedSetOf()).packaging
        // O tipo omitido num POM lê-se como `jar`; quem sabe se é um AAR é o POM do próprio artefacto.
        val extension = when {
            node.extension == "pom" || packaging == "pom" -> return null
            packaging == "aar" && node.classifier.isNullOrBlank() -> "aar"
            node.extension == "auto" -> "jar"
            else -> node.extension
        }
        val file = obtain(node.coordinate, extension, node.classifier)
        return MavenResolvedArtifact(node.coordinate, extension, file, node.depth, node.requestedBy, node.scope)
    }

    /** O ficheiro incluído na app, o que já está em cache ou, em último caso, o da rede. */
    private fun obtain(coordinate: MavenCoordinate, extension: String, classifier: String?): File {
        offline?.find(coordinate.path(extension, classifier))?.let { return it }
        val cached = cachedFile(coordinate, extension, classifier)
        if (!cached.isFile || cached.length() == 0L) downloadIntoCache(coordinate, extension, classifier, cached)
        return cached
    }

    /** POMs lidos pela última resolução, incluindo pais e BOMs. */
    internal fun usedPoms(): List<File> = pomCache.keys.map { obtain(it, "pom", null) }

    private val MavenCoordinate.key: String get() = "$group:$artifact"

    private fun loadPom(coordinate: MavenCoordinate, loading: LinkedHashSet<MavenCoordinate>): PomModel {
        pomCache[coordinate]?.let { return it }
        if (!loading.add(coordinate)) {
            throw BuildEngineException("Ciclo de POM Maven: " + (loading + coordinate).joinToString(" -> "))
        }

        try {
            val pomFile = obtain(coordinate, "pom", null)
            if (pomFile.length() > maxPomBytes) throw BuildEngineException("POM demasiado grande: " + coordinate)

            val document = parsePom(pomFile.readBytes())
            val root = document.documentElement ?: throw BuildEngineException("POM vazio: " + coordinate)

            val parentModel = root.child("parent")?.let { parent ->
                val parentCoordinate = MavenCoordinate(
                    parent.childText("groupId") ?: "",
                    parent.childText("artifactId") ?: "",
                    parent.childText("version") ?: "",
                )
                validateCoordinate(parentCoordinate)
                loadPom(parentCoordinate, loading)
            }

            val properties = linkedMapOf<String, String>()
            parentModel?.properties?.let(properties::putAll)
            root.child("properties")?.childElements()?.forEach { property ->
                properties[property.tagName] = property.textContent.trim()
            }

            val group = resolve(root.childText("groupId") ?: parentModel?.coordinate?.group ?: coordinate.group, properties)
            val artifact = resolve(root.childText("artifactId") ?: coordinate.artifact, properties)
            val version = resolve(root.childText("version") ?: parentModel?.coordinate?.version ?: coordinate.version, properties)
            properties["project.groupId"] = group
            properties["pom.groupId"] = group
            properties["project.artifactId"] = artifact
            properties["pom.artifactId"] = artifact
            properties["project.version"] = version
            properties["pom.version"] = version

            // Reavalia propriedades encadeadas, por exemplo compose.version -> bom.version.
            for (round in 1..8) {
                val chained = properties.filterValues { PROPERTY_START in it }
                if (chained.isEmpty()) break
                chained.forEach { (name, value) -> properties[name] = resolve(value, properties, allowUnresolved = true) }
            }

            val effective = MavenCoordinate(group, artifact, version)
            validateCoordinate(effective)
            if (effective != coordinate) {
                throw BuildEngineException(
                    "O POM declara " + effective + " mas foi pedido " + coordinate + "."
                )
            }

            val managed = linkedMapOf<String, String>()
            parentModel?.managedVersions?.let(managed::putAll)
            root.child("dependencyManagement")?.child("dependencies")?.childElements("dependency")?.forEach { dep ->
                val depGroup = dep.childText("groupId")?.let { resolve(it, properties) } ?: return@forEach
                val depArtifact = dep.childText("artifactId")?.let { resolve(it, properties) } ?: return@forEach
                val depVersion = dep.childText("version")?.let { exactVersion(resolve(it, properties, true)) } ?: return@forEach
                val depType = dep.childText("type")?.let { resolve(it, properties) } ?: "jar"
                val depScope = dep.childText("scope")?.let { resolve(it, properties) } ?: "compile"
                // BOM imports são tratados numa etapa própria; não os interpretamos como JARs.
                if (depType == "pom" && depScope == "import") {
                    validateVersion(depVersion, depGroup + ":" + depArtifact)
                    val bom = loadPom(MavenCoordinate(depGroup, depArtifact, depVersion), loading)
                    managed.putAll(bom.managedVersions)
                } else {
                    validateVersion(depVersion, depGroup + ":" + depArtifact)
                    managed[depGroup + ":" + depArtifact] = depVersion
                }
            }

            val dependenciesByKey = linkedMapOf<String, PomDependency>()
            parentModel?.dependencies?.forEach { inherited ->
                dependenciesByKey[inherited.coordinate.group + ":" + inherited.coordinate.artifact] = inherited
            }
            root.child("dependencies")?.childElements("dependency")?.forEach { dep ->
                val depGroup = dep.childText("groupId")?.let { resolve(it, properties) } ?: return@forEach
                val depArtifact = dep.childText("artifactId")?.let { resolve(it, properties) } ?: return@forEach
                val key = depGroup + ":" + depArtifact
                val rawVersion = dep.childText("version")?.let { exactVersion(resolve(it, properties, true)) }
                val depVersion = rawVersion?.takeIf { !it.contains("$" + "{") } ?: managed[key]
                    ?: throw BuildEngineException("Dependência sem versão nem dependencyManagement: " + key)
                val scope = dep.childText("scope")?.let { resolve(it, properties) } ?: "compile"
                val optional = dep.childText("optional")?.equals("true", true) == true
                if (optional || scope !in setOf("compile", "runtime")) return@forEach

                val type = dep.childText("type")?.let { resolve(it, properties) } ?: "jar"
                if (type !in setOf("jar", "aar", "pom")) {
                    throw BuildEngineException("Tipo Maven não suportado: " + type + " em " + key)
                }
                validateVersion(depVersion, key)
                val exclusions = dep.child("exclusions")?.childElements("exclusion")
                    ?.mapNotNull { exclusion ->
                        val excludedGroup = exclusion.childText("groupId")?.let { resolve(it, properties) }
                        val excludedArtifact = exclusion.childText("artifactId")?.let { resolve(it, properties) }
                        if (excludedGroup != null && excludedArtifact != null) "$excludedGroup:$excludedArtifact" else null
                    }?.toSet().orEmpty()

                dependenciesByKey[key] = PomDependency(
                    MavenCoordinate(depGroup, depArtifact, depVersion),
                    type,
                    dep.childText("classifier")?.let { resolve(it, properties) },
                    scope,
                    exclusions,
                )
            }

            val model = PomModel(
                effective,
                root.childText("packaging")?.let { resolve(it, properties) } ?: "jar",
                properties.toMap(),
                managed.toMap(),
                dependenciesByKey.values.toList(),
            )
            pomCache[coordinate] = model
            return model
        } finally {
            loading.remove(coordinate)
        }
    }

    private fun downloadIntoCache(
        coordinate: MavenCoordinate,
        extension: String,
        classifier: String?,
        destination: File,
    ) {
        destination.parentFile?.mkdirs()
        val path = coordinate.path(extension, classifier)
        val failures = mutableListOf<String>()
        // Tudo o que é Android está no repositório da Google; o resto quase sempre no Maven Central.
        val android = GOOGLE_GROUPS.any { coordinate.group == it || coordinate.group.startsWith("$it.") }
        repositories.sortedBy { (it.id == "google") != android }.forEach { repository ->
            val url = repository.normalizedBaseUrl + "/" + path
            try {
                downloader.download(url, destination, DownloadProgressListener {})
                if (destination.isFile && destination.length() > 0L) return
                failures += repository.id + ": resposta vazia"
            } catch (error: Exception) {
                destination.delete()
                failures += repository.id + ": " + (error.message ?: error.javaClass.simpleName)
            }
        }
        throw BuildEngineException(
            "Não foi possível obter " + coordinate + " (" + extension + "). " + failures.joinToString("; ")
        )
    }

    private fun cachedFile(coordinate: MavenCoordinate, extension: String, classifier: String?): File {
        validateCoordinate(coordinate)
        validateExtension(extension, false)
        val fileName = buildString {
            append(coordinate.artifact).append('-').append(coordinate.version)
            if (!classifier.isNullOrBlank()) append('-').append(classifier)
            append('.').append(extension)
        }
        val destination = File(
            File(File(cacheDirectory, coordinate.group.replace('.', File.separatorChar)), coordinate.artifact),
            coordinate.version + File.separator + fileName,
        )
        val root = cacheDirectory.canonicalFile
        val canonical = destination.canonicalFile
        if (!canonical.path.startsWith(root.path + File.separator)) {
            throw BuildEngineException("Caminho de cache Maven fora da raiz: " + destination)
        }
        return destination
    }

    private fun parsePom(bytes: ByteArray): org.w3c.dom.Document {
        if (bytes.size > maxPomBytes) throw BuildEngineException("POM excede o limite de bytes.")
        try {
            return SafeXml.parse(bytes, namespaceAware = false)
        } catch (error: Exception) {
            throw BuildEngineException("POM XML inválido ou inseguro: " + error.message)
        }
    }

    private fun resolve(value: String, properties: Map<String, String>, allowUnresolved: Boolean = false): String {
        var result = value.trim()
        // Quase nenhum valor tem propriedades, e um grafo Compose lê milhares: evita a expressão regular.
        for (round in 1..8) {
            if (PROPERTY_START !in result) return result
            val next = PROPERTY.replace(result) { match -> properties[match.groupValues[1]] ?: match.value }
            if (next == result) break
            result = next
        }
        if (!allowUnresolved && PROPERTY.containsMatchIn(result)) {
            throw BuildEngineException("Propriedade Maven não resolvida: " + value)
        }
        return result
    }

    private fun isToken(value: String): Boolean =
        value.isNotEmpty() && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }

    private fun validateCoordinate(coordinate: MavenCoordinate) {
        if (!isToken(coordinate.group) || !isToken(coordinate.artifact)) {
            throw BuildEngineException("Coordenada Maven inválida: " + coordinate)
        }
        validateVersion(coordinate.version, coordinate.group + ":" + coordinate.artifact)
    }

    private fun validateVersion(version: String, artifact: String) {
        if (!isToken(version) || version[0] in "._-") {
            throw BuildEngineException("Versão dinâmica ou inválida recusada em " + artifact + ": " + version)
        }
    }

    /** `[1.2]` é, em Maven, "exatamente 1.2"; é assim que a AndroidX alinha os seus artefactos. */
    private fun exactVersion(version: String): String =
        if (version.startsWith('[') && version.endsWith(']') && ',' !in version) version.substring(1, version.length - 1).trim() else version

    private fun validateScope(scope: String) {
        if (scope !in setOf("compile", "runtime", "provided")) {
            throw BuildEngineException("Scope Maven não suportado: " + scope)
        }
    }

    private fun validateExtension(extension: String, allowAuto: Boolean) {
        val allowed = if (allowAuto) setOf("auto", "jar", "aar", "pom") else setOf("jar", "aar", "pom")
        if (extension !in allowed) throw BuildEngineException("Extensão Maven não suportada: " + extension)
    }

    private fun Element.child(name: String): Element? = childElements().firstOrNull { it.tagName == name }
    private fun Element.childText(name: String): String? = child(name)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
    private fun Element.childElements(name: String? = null): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && (name == null || node.tagName == name)) result += node
        }
        return result
    }

    companion object {
        private const val MAX_ROUNDS = 500
        private val GOOGLE_GROUPS = listOf("androidx", "com.android", "com.google.android", "com.google.firebase")
        private val SCOPE_ORDER = listOf("provided", "runtime", "compile")

        private const val PROPERTY_START = "\${"
        private val PROPERTY = Regex("""\$\{([^}]+)\}""")

        /** `1.10.0-rc01` -> 1, 10, 0, rc, 01. */
        private fun versionParts(version: String): List<String> {
            val parts = mutableListOf<String>()
            var start = -1
            for (index in 0..version.length) {
                val char = version.getOrNull(index)
                val previous = if (start >= 0) version[index - 1] else null
                val continues = char != null && previous != null && char.isLetterOrDigit() && char.isDigit() == previous.isDigit()
                if (continues) continue
                if (start >= 0) parts += version.substring(start, index)
                start = if (char != null && char.isLetterOrDigit()) index else -1
            }
            return parts
        }

        /** Compara versões como o Gradle: números por valor e uma pré-versão antes da versão final. */
        fun compareVersions(first: String, second: String): Int {
            if (first == second) return 0
            val a = versionParts(first)
            val b = versionParts(second)
            for (index in 0 until maxOf(a.size, b.size)) {
                val left = a.getOrNull(index)
                val right = b.getOrNull(index)
                val leftNumber = left?.toBigIntegerOrNull()
                val rightNumber = right?.toBigIntegerOrNull()
                val order = when {
                    left == null -> if (rightNumber != null) -1 else 1
                    right == null -> if (leftNumber != null) 1 else -1
                    leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                    leftNumber != null -> 1
                    rightNumber != null -> -1
                    else -> left.compareTo(right, ignoreCase = true)
                }
                if (order != 0) return order
            }
            return 0
        }

        fun defaultRepositories(): List<MavenRepository> = listOf(
            MavenRepository("google", "https://dl.google.com/dl/android/maven2"),
            MavenRepository("maven-central", "https://repo1.maven.org/maven2"),
        )
    }
}
