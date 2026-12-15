package com.amatchstudio.code.buildengine

import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.SAXException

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
 * A resolução é breadth-first: a versão encontrada no nível mais próximo vence.
 */
class MavenDependencyResolver(
    private val cacheDirectory: File,
    private val downloader: Downloader = HttpDownloader(),
    private val repositories: List<MavenRepository> = defaultRepositories(),
    private val maxPomBytes: Int = 5 * 1024 * 1024,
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

    private val pomCache = mutableMapOf<MavenCoordinate, PomModel>()

    fun resolve(roots: List<MavenDependencyRequest>): MavenResolutionResult {
        require(roots.isNotEmpty()) { "Declare pelo menos uma dependência Maven." }
        require(repositories.isNotEmpty()) { "Configure pelo menos um repositório Maven." }
        cacheDirectory.mkdirs()
        pomCache.clear()

        val queue = ArrayDeque<Pending>()
        roots.forEach { root ->
            validateCoordinate(root.coordinate)
            validateExtension(root.extension, true)
            validateScope(root.scope)
            queue.addLast(Pending(root.coordinate, root.extension, root.classifier, 0, null, root.exclusions, root.scope))
        }

        val selected = linkedMapOf<String, String>()
        val artifacts = mutableListOf<MavenResolvedArtifact>()
        val conflicts = mutableListOf<MavenVersionConflict>()

        while (queue.isNotEmpty()) {
            val pending = queue.removeFirst()
            val key = pending.coordinate.group + ":" + pending.coordinate.artifact
            if (key in pending.exclusions) continue

            val selectedVersion = selected[key]
            if (selectedVersion != null) {
                if (selectedVersion != pending.coordinate.version) {
                    conflicts += MavenVersionConflict(
                        pending.coordinate.group,
                        pending.coordinate.artifact,
                        selectedVersion,
                        pending.coordinate.version,
                    )
                }
                continue
            }
            selected[key] = pending.coordinate.version

            val model = loadPom(pending.coordinate, linkedSetOf())
            val extension = when (pending.extension) {
                "auto" -> when (model.packaging) {
                    "aar" -> "aar"
                    "pom" -> "pom"
                    else -> "jar"
                }
                else -> pending.extension
            }

            if (extension != "pom") {
                val artifactFile = cachedFile(pending.coordinate, extension, pending.classifier)
                if (!artifactFile.isFile || artifactFile.length() == 0L) {
                    downloadIntoCache(pending.coordinate, extension, pending.classifier, artifactFile)
                }
                artifacts += MavenResolvedArtifact(
                    pending.coordinate, extension, artifactFile, pending.depth, pending.requestedBy, pending.scope
                )
            }

            if (pending.scope != "provided") {
                model.dependencies.forEach { dependency ->
                    val dependencyKey = dependency.coordinate.group + ":" + dependency.coordinate.artifact
                    if (dependencyKey !in pending.exclusions) {
                        val effectiveScope = if (pending.scope == "runtime") "runtime" else dependency.scope
                        queue.addLast(
                            Pending(
                                dependency.coordinate,
                                dependency.type,
                                dependency.classifier,
                                pending.depth + 1,
                                pending.coordinate.toString(),
                                pending.exclusions + dependency.exclusions,
                                effectiveScope,
                            )
                        )
                    }
                }
            }
        }
        return MavenResolutionResult(artifacts, conflicts.distinct())
    }

    private fun loadPom(coordinate: MavenCoordinate, loading: LinkedHashSet<MavenCoordinate>): PomModel {
        pomCache[coordinate]?.let { return it }
        if (!loading.add(coordinate)) {
            throw BuildEngineException("Ciclo de POM Maven: " + (loading + coordinate).joinToString(" -> "))
        }

        try {
            val pomFile = cachedFile(coordinate, "pom", null)
            if (!pomFile.isFile || pomFile.length() == 0L) {
                downloadIntoCache(coordinate, "pom", null, pomFile)
            }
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
            repeat(8) {
                properties.toMap().forEach { (name, value) ->
                    properties[name] = resolve(value, properties, allowUnresolved = true)
                }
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
                val depVersion = dep.childText("version")?.let { resolve(it, properties, true) } ?: return@forEach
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
                val rawVersion = dep.childText("version")?.let { resolve(it, properties, true) }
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
        repositories.forEach { repository ->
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
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> throw SAXException("Entidades externas recusadas.") }
            return builder.parse(bytes.inputStream())
        } catch (error: Exception) {
            throw BuildEngineException("POM XML inválido ou inseguro: " + error.message)
        }
    }

    private fun resolve(value: String, properties: Map<String, String>, allowUnresolved: Boolean = false): String {
        var result = value.trim()
        val propertyPattern = Regex("""\$\{([^}]+)}""")
        repeat(8) {
            val next = propertyPattern.replace(result) { match ->
                properties[match.groupValues[1]] ?: match.value
            }
            if (next == result) return@repeat
            result = next
        }
        if (!allowUnresolved && propertyPattern.containsMatchIn(result)) {
            throw BuildEngineException("Propriedade Maven não resolvida: " + value)
        }
        return result
    }

    private fun validateCoordinate(coordinate: MavenCoordinate) {
        val token = Regex("^[A-Za-z0-9_.-]+$")
        if (!token.matches(coordinate.group) || !token.matches(coordinate.artifact)) {
            throw BuildEngineException("Coordenada Maven inválida: " + coordinate)
        }
        validateVersion(coordinate.version, coordinate.group + ":" + coordinate.artifact)
    }

    private fun validateVersion(version: String, artifact: String) {
        if (!Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$").matches(version)) {
            throw BuildEngineException("Versão dinâmica ou inválida recusada em " + artifact + ": " + version)
        }
    }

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
        fun defaultRepositories(): List<MavenRepository> = listOf(
            MavenRepository("google", MavenArtifactDownloader.GOOGLE_MAVEN),
            MavenRepository("maven-central", MavenArtifactDownloader.MAVEN_CENTRAL),
        )
    }
}
