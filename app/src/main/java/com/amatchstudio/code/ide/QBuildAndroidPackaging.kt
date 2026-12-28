package com.amatchstudio.code.ide

import com.amatchstudio.code.buildengine.BuildEngineException
import com.amatchstudio.code.buildengine.QBuildNativeCompilationResult
import com.amatchstudio.code.buildengine.QBuildResolvedModuleDependencies
import com.amatchstudio.code.projectmodel.BuildModuleType
import com.amatchstudio.code.projectmodel.BuildWorkspace
import java.io.File
import java.security.MessageDigest
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Merges the Android inputs that belong to a QBuild application before AAPT2 linking.
 * Conflicting resource/asset paths fail explicitly instead of silently overwriting files.
 */
internal object QBuildAndroidPackaging {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val TOOLS_NS = "http://schemas.android.com/tools"
    private const val MAX_MERGED_FILES = 20_000
    private const val MAX_MERGED_FILE_BYTES = 64L * 1024 * 1024

    fun mergeResources(
        inputs: List<Pair<String, File>>,
        destination: File,
    ): File? {
        val usable = inputs.filter { it.second.isDirectory }
        if (usable.isEmpty()) return null
        destination.deleteRecursively()
        require(destination.mkdirs() || destination.isDirectory) {
            "Não foi possível criar a pasta temporária de recursos QBuild."
        }
        val root = destination.canonicalFile
        val seen = linkedMapOf<String, File>()
        var copied = 0

        usable.forEachIndexed { index, (owner, directory) ->
            val sourceRoot = directory.canonicalFile
            usableRootCheck(sourceRoot, directory)
            val prefix = sourceRoot.path + File.separator
            sourceRoot.walkTopDown()
                .onEnter { it == sourceRoot || it.canonicalPath.startsWith(prefix) }
                .filter { it.isFile }
                .map { it.path.removePrefix(prefix).replace(File.separatorChar, '/') to it }
                .sortedBy { it.first }
                .forEach { (relative, source) ->
                    val canonicalSource = source.canonicalFile
                    if (!canonicalSource.path.startsWith(prefix)) {
                        throw BuildEngineException("Recurso simbólico sai da pasta de origem: ${source.path}")
                    }
                    if (canonicalSource.length() > MAX_MERGED_FILE_BYTES) {
                        throw BuildEngineException("Recurso excede o limite permitido: ${source.path}")
                    }
                    val valuesDirectory = relative.substringBefore('/').startsWith("values", ignoreCase = true)
                    val outputRelative = if (valuesDirectory) {
                        val parent = relative.substringBeforeLast('/', "")
                        val leaf = relative.substringAfterLast('/')
                        val ownerPrefix = owner.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(30).ifBlank { "module$index" }
                        listOf(parent, "qbuild_${ownerPrefix}_$leaf").filter { it.isNotBlank() }.joinToString("/")
                    } else {
                        relative
                    }
                    val target = File(root, outputRelative).canonicalFile
                    if (!target.path.startsWith(root.path + File.separator)) {
                        throw BuildEngineException("Caminho de recurso QBuild inválido: $outputRelative")
                    }
                    val previous = seen[outputRelative]
                    if (previous != null) {
                        if (!sameBytes(previous, canonicalSource)) {
                            throw BuildEngineException(
                                "Conflito de recurso '$outputRelative' entre módulos/dependências. Renomeia um dos recursos.",
                            )
                        }
                        return@forEach
                    }
                    target.parentFile?.mkdirs()
                    canonicalSource.copyTo(target, overwrite = false)
                    seen[outputRelative] = target
                    copied++
                    if (copied > MAX_MERGED_FILES) {
                        throw BuildEngineException("O workspace excede o limite de $MAX_MERGED_FILES recursos.")
                    }
                }
        }
        return destination.takeIf { copied > 0 }
    }

    fun mergeManifest(
        baseManifest: File,
        dependencyManifests: List<File>,
        outputManifest: File,
        applicationId: String,
    ): File {
        require(baseManifest.isFile) { "Manifesto Android principal não encontrado." }
        val document = parseManifest(baseManifest)
        val root = document.documentElement
            ?: throw BuildEngineException("Manifesto Android principal sem elemento raiz.")
        if (root.tagName != "manifest") throw BuildEngineException("O elemento raiz do manifesto precisa ser <manifest>.")
        val basePackage = root.getAttribute("package").ifBlank { applicationId }
        root.setAttribute("package", basePackage)

        dependencyManifests.distinctBy { it.canonicalPath }.forEach { source ->
            if (!source.isFile) return@forEach
            val dependencyDocument = parseManifest(source)
            val dependencyRoot = dependencyDocument.documentElement ?: return@forEach
            if (dependencyRoot.tagName != "manifest") {
                throw BuildEngineException("Manifesto de dependência inválido: ${source.path}")
            }
            replacePlaceholders(dependencyRoot, applicationId)
            mergeAttributes(root, dependencyRoot, skipPackage = true)
            childElements(dependencyRoot).forEach { child ->
                if (child.tagName == "uses-sdk") return@forEach
                mergeChild(document, root, child)
            }
        }

        outputManifest.parentFile?.mkdirs()
        writeXml(document, outputManifest)
        return outputManifest
    }

    fun ensurePackageName(manifest: File, packageName: String) {
        val document = parseManifest(manifest)
        val root = document.documentElement
            ?: throw BuildEngineException("Manifesto Android sem elemento raiz.")
        root.setAttribute("package", packageName)
        writeXml(document, manifest)
    }

    fun applySdkVersions(manifest: File, minSdk: Int, targetSdk: Int) {
        require(minSdk in 1..targetSdk) { "minSdk/targetSdk inválidos no manifesto QBuild." }
        val document = parseManifest(manifest)
        val root = document.documentElement
            ?: throw BuildEngineException("Manifesto Android sem elemento raiz.")
        var usesSdk = childElements(root).firstOrNull { it.tagName == "uses-sdk" }
        if (usesSdk == null) {
            usesSdk = document.createElement("uses-sdk")
            val application = childElements(root).firstOrNull { it.tagName == "application" }
            if (application != null) root.insertBefore(usesSdk, application) else root.appendChild(usesSdk)
        }
        usesSdk.setAttributeNS(ANDROID_NS, "android:minSdkVersion", minSdk.toString())
        usesSdk.setAttributeNS(ANDROID_NS, "android:targetSdkVersion", targetSdk.toString())
        writeXml(document, manifest)
    }

    fun collectApkEntries(
        moduleAssets: List<Pair<String, File>>,
        resolvedDependencies: List<QBuildResolvedModuleDependencies>,
        nativeCompilation: QBuildNativeCompilationResult,
        nativeRuntimeLibrary: File?,
    ): Map<String, String> {
        val entries = linkedMapOf<String, File>()

        fun addEntry(path: String, file: File) {
            if (!file.isFile) throw BuildEngineException("Entrada de APK não encontrada: ${file.path}")
            val previous = entries[path]
            if (previous != null) {
                if (!sameBytes(previous, file)) {
                    throw BuildEngineException("Duas dependências tentam fornecer a entrada '$path' no APK.")
                }
                return
            }
            entries[path] = file
        }

        moduleAssets.forEach { (owner, directory) ->
            if (!directory.isDirectory) return@forEach
            val root = directory.canonicalFile
            usableRootCheck(root, directory)
            root.walkTopDown()
                .onEnter { it.canonicalFile.toPath().startsWith(root.toPath()) }
                .filter { it.isFile }
                .forEach { source ->
                    val canonical = source.canonicalFile
                    if (!canonical.toPath().startsWith(root.toPath())) {
                        throw BuildEngineException("Asset simbólico sai da pasta de origem: ${source.path}")
                    }
                    val relative = source.relativeTo(root).invariantSeparatorsPath
                    addEntry("assets/$relative", canonical)
                }
        }

        resolvedDependencies.flatMap { it.aarDependencies }.forEach { dependency ->
            dependency.contents.assetsDirectory?.let { assets ->
                if (assets.isDirectory) {
                    val root = assets.canonicalFile
                    root.walkTopDown()
                        .onEnter { it.canonicalFile.toPath().startsWith(root.toPath()) }
                        .filter { it.isFile }
                        .forEach { file ->
                            val canonical = file.canonicalFile
                            if (!canonical.toPath().startsWith(root.toPath())) {
                                throw BuildEngineException("Asset de AAR sai da pasta extraída: ${file.path}")
                            }
                            addEntry("assets/${file.relativeTo(root).invariantSeparatorsPath}", canonical)
                        }
                }
            }
            dependency.contents.jniLibraries.forEach { (abi, libraries) ->
                // Com código C++ próprio só há bibliotecas para este aparelho: outra pasta de ABI faria o
                // Android escolhê-la e não encontrar o código da app.
                if (nativeCompilation.moduleOutputs.isNotEmpty() && abi != com.amatchstudio.code.buildengine.DeviceAbi.current.abi) return@forEach
                libraries.forEach { library -> addEntry("lib/$abi/${library.name}", library) }
            }
        }

        nativeCompilation.moduleOutputs.values.forEach { output ->
            addEntry("lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/${output.sharedLibrary.name}", output.sharedLibrary)
        }
        if (nativeCompilation.moduleOutputs.isNotEmpty() && nativeRuntimeLibrary != null) {
            addEntry("lib/${com.amatchstudio.code.buildengine.DeviceAbi.current.abi}/libc++_shared.so", nativeRuntimeLibrary)
        }
        return entries.mapValues { it.value.absolutePath }
    }

    private fun parseManifest(file: File): Document = try {
        com.amatchstudio.code.buildengine.SafeXml.parse(file.readBytes(), namespaceAware = true)
    } catch (error: Exception) {
        throw BuildEngineException("Manifesto Android inválido ou inseguro (${file.name}): ${error.message}")
    }

    private fun replacePlaceholders(element: Element, applicationId: String) {
        val attributes = (0 until element.attributes.length).map { element.attributes.item(it) }
        for (attribute in attributes) {
            if (attribute.namespaceURI == TOOLS_NS) {
                // `node="merge"` é o que já fazemos; as notas do lint não interessam ao APK.
                val harmless = attribute.localName !in setOf("node", "replace", "remove", "removeAll", "strict") ||
                    (attribute.localName == "node" && attribute.nodeValue == "merge")
                if (!harmless) {
                    throw BuildEngineException("A diretiva tools:${attribute.localName}=\"${attribute.nodeValue}\" não é suportada no merge QBuild de manifestos.")
                }
                element.removeAttributeNode(attribute as org.w3c.dom.Attr)
                continue
            }
            val replaced = attribute.nodeValue
                .replace("${'$'}{applicationId}", applicationId)
                .replace("${'$'}{packageName}", applicationId)
            if (replaced.contains("${'$'}{")) {
                throw BuildEngineException("Placeholder de manifesto não suportado: ${attribute.nodeValue}")
            }
            attribute.nodeValue = replaced
        }
        childElements(element).forEach { replacePlaceholders(it, applicationId) }
    }

    private fun mergeChild(document: Document, targetParent: Element, sourceChild: Element) {
        if (sourceChild.tagName == "uses-sdk") return
        val key = elementKey(sourceChild)
        val existing = if (key == null) null else childElements(targetParent).firstOrNull {
            elementKey(it) == key
        }
        if (existing == null) {
            targetParent.appendChild(document.importNode(sourceChild, true))
            return
        }

        mergeAttributes(existing, sourceChild)
        childElements(sourceChild).forEach { nested ->
            if (nested.tagName != "uses-sdk") mergeChild(document, existing, nested)
        }
    }

    private fun elementKey(element: Element): String? {
        if (element.tagName == "application") return "application"
        val name = element.getAttributeNS(ANDROID_NS, "name").ifBlank { return null }
        return element.tagName + ":" + name
    }

    private fun mergeAttributes(target: Element, source: Element, skipPackage: Boolean = false) {
        val attributes = source.attributes
        for (index in 0 until attributes.length) {
            val attribute = attributes.item(index)
            if (attribute.nodeName == "xmlns" || attribute.nodeName.startsWith("xmlns:")) continue
            if (skipPackage && attribute.nodeName == "package") continue
            val namespace = attribute.namespaceURI
            val localName = attribute.localName ?: attribute.nodeName
            val hasAttribute = if (namespace != null) target.hasAttributeNS(namespace, localName)
                else target.hasAttribute(attribute.nodeName)
            if (!hasAttribute) {
                if (namespace != null) target.setAttributeNS(namespace, attribute.nodeName, attribute.nodeValue)
                else target.setAttribute(attribute.nodeName, attribute.nodeValue)
            }
            // The app manifest wins on conflicting attributes; missing library attributes are inherited.
        }
    }

    private fun childElements(parent: Element): List<Element> {
        val children = mutableListOf<Element>()
        val nodes = parent.childNodes
        for (index in 0 until nodes.length) {
            val child = nodes.item(index)
            if (child is Element) children += child
        }
        return children
    }

    private fun writeXml(document: Document, output: File) {
        try {
            val transformerFactory = TransformerFactory.newInstance()
            runCatching { transformerFactory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { transformerFactory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "") }
            val transformer = transformerFactory.newTransformer().apply {
                setOutputProperty(OutputKeys.ENCODING, "UTF-8")
                setOutputProperty(OutputKeys.INDENT, "yes")
                setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
            }
            output.outputStream().use { stream ->
                transformer.transform(DOMSource(document), StreamResult(stream))
            }
        } catch (error: Exception) {
            throw BuildEngineException("Não foi possível gravar o manifesto Android mesclado: ${error.message}")
        }
    }

    private fun usableRootCheck(canonical: File, original: File) {
        if (!canonical.isDirectory) {
            throw BuildEngineException("Diretório de entrada não existe: ${original.path}")
        }
    }

    private fun sameBytes(first: File, second: File): Boolean {
        if (first.length() != second.length()) return false
        val digest = MessageDigest.getInstance("SHA-256")
        fun hash(file: File): ByteArray {
            digest.reset()
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest()
        }
        return hash(first).contentEquals(hash(second))
    }
}
