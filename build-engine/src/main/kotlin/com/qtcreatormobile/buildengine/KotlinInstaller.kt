package com.qtcreatormobile.buildengine

/**
 * Conjunto curado (nao resolucao transitiva automatica de POM) das bibliotecas
 * essenciais para compilar um app Kotlin com Jetpack Compose + Material3.
 * A lista e deliberadamente explicita; dependencias transitivas completas
 * exigiriam um resolvedor Maven recursivo.
 */
object ComposeMaterial3Artifacts {
    private const val ANDROIDX_ANNOTATION_VERSION = "1.9.1"
    private const val ANDROIDX_COLLECTION_VERSION = "1.5.0"
    const val KOTLIN_VERSION = "2.5.0"
    const val COMPILER_ZIP_SHA256 = "eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27"

    /** (coordenada, "aar" ou "jar", repositorio) */
    val artifacts: List<Triple<MavenCoordinate, String, String>> = listOf(
        Triple(MavenCoordinate("org.jetbrains.kotlin", "kotlin-stdlib", KOTLIN_VERSION), "jar", MavenArtifactDownloader.MAVEN_CENTRAL),
        Triple(MavenCoordinate("androidx.annotation", "annotation-jvm", ANDROIDX_ANNOTATION_VERSION), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.collection", "collection-jvm", ANDROIDX_COLLECTION_VERSION), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.runtime", "runtime", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-graphics", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-unit", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-text", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.foundation", "foundation", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.foundation", "foundation-layout", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.animation", "animation", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material3", "material3", "1.4.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material", "material-ripple", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material", "material-icons-core", "1.12.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.activity", "activity-compose", "1.13.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.activity", "activity", "1.13.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-runtime", "2.10.0"), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-common", "2.10.0"), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
    )

    val composeCompilerPlugin = MavenCoordinate("org.jetbrains.kotlin", "kotlin-compose-compiler-plugin-embeddable", KOTLIN_VERSION)
}

/**
 * Instala o compilador Kotlin, o plugin Compose e as bibliotecas Compose.
 * A compilacao usa os JARs em lib/ via java Android, nao o script bin/kotlinc.
 */
class KotlinInstaller(
    private val releaseResolver: GitHubReleaseResolver = GitHubReleaseResolver(),
    private val mavenDownloader: MavenArtifactDownloader = MavenArtifactDownloader(),
    private val downloader: Downloader = HttpDownloader(),
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
    private val expectedCompilerSha256: String = ComposeMaterial3Artifacts.COMPILER_ZIP_SHA256,
) : ToolchainInstaller {

    override fun install(installRootDir: java.io.File) {
        stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
        val kotlinVersion = ComposeMaterial3Artifacts.KOTLIN_VERSION
        val kotlincUrl = releaseResolver.resolveAssetUrl(
            owner = "JetBrains",
            repo = "kotlin",
            tag = "v$kotlinVersion",
            exactAssetName = "kotlin-compiler-$kotlinVersion.zip",
        )
        require(expectedCompilerSha256.matches(Regex("^[a-fA-F0-9]{64}$"))) {
            "O SHA-256 esperado do compilador Kotlin é inválido."
        }
        val verifiedDownloader = object : Downloader {
            override fun download(url: String, destination: java.io.File, listener: DownloadProgressListener) {
                downloader.download(url, destination, listener)
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                destination.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedCompilerSha256, ignoreCase = true)) {
                    destination.delete()
                    java.io.File(destination.parentFile, destination.name + ".source").delete()
                    throw BuildEngineException(
                        "O ZIP do compilador Kotlin falhou na validação SHA-256. O ficheiro foi descartado; tenta novamente."
                    )
                }
            }
        }
        RemoteToolchainInstaller(
            downloadUrl = kotlincUrl,
            downloader = verifiedDownloader,
            extractor = ArchiveExtractors.forUrl(kotlincUrl),
            flattenAfterExtract = true,
            progressListener = progressListener,
            stageListener = stageListener,
        ).install(installRootDir)

        // O JAR do Kotlin inclui JAnsi Linux/glibc; o runtime da app usa Android/Bionic.
        // Remover apenas esse JNI incompativel mantem as classes Java e permite fallback sem terminal nativo.
        AndroidJansiNativeSanitizer.sanitize(installRootDir)

        val requiredCompilerFiles = listOf(
            "lib/kotlin-preloader.jar",
            "lib/kotlin-compiler.jar",
        )
        val missing = requiredCompilerFiles.filterNot { java.io.File(installRootDir, it).isFile }
        if (missing.isNotEmpty()) {
            throw BuildEngineException(
                "A distribuicao Kotlin foi extraida, mas faltam os ficheiros do compilador: ${missing.joinToString()}."
            )
        }

        stageListener.onStageChanged(ToolchainStage.EXTRACTING)
        val libsDir = java.io.File(installRootDir, "compose-libs")
        libsDir.mkdirs()

        downloadJarInto(libsDir, ComposeMaterial3Artifacts.composeCompilerPlugin, "jar", MavenArtifactDownloader.MAVEN_CENTRAL)

        val total = ComposeMaterial3Artifacts.artifacts.size
        ComposeMaterial3Artifacts.artifacts.forEachIndexed { index, (coordinate, packaging, repo) ->
            downloadJarInto(libsDir, coordinate, packaging, repo)
            progressListener.onProgress(DownloadProgress((index + 1).toLong(), total.toLong()))
        }
        java.io.File(installRootDir, ".kotlin-version").writeText(ComposeMaterial3Artifacts.KOTLIN_VERSION)
    }

    private fun downloadJarInto(libsDir: java.io.File, coordinate: MavenCoordinate, packaging: String, repo: String) {
        val finalJar = java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}.jar")
        if (finalJar.exists() && finalJar.length() > 0L) return

        if (packaging == "jar") {
            mavenDownloader.download(repo, coordinate, "jar", finalJar)
            if (!finalJar.isFile || finalJar.length() == 0L) {
                finalJar.delete()
                throw BuildEngineException("O artefacto Maven veio vazio: ${coordinate.group}:${coordinate.artifact}:${coordinate.version}.")
            }
            return
        }

        val aarFile = java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}.aar.tmp")
        val androidVariant = coordinate.copy(artifact = coordinate.artifact + "-android")
        try {
            aarFile.delete()
            try {
                mavenDownloader.download(repo, coordinate, "aar", aarFile)
            } catch (baseError: Exception) {
                // AndroidX multiplatform publica alguns módulos sem sufixo apenas como metadados.
                // O artefacto binário Android correspondente usa o sufixo -android.
                if (!baseError.message.orEmpty().contains("HTTP 404")) throw baseError
                aarFile.delete()
                mavenDownloader.download(repo, androidVariant, "aar", aarFile)
            }

            try {
                AarClassesJarExtractor.extractClassesJar(aarFile, finalJar)
            } catch (error: BuildEngineException) {
                if (!error.message.orEmpty().startsWith("AAR sem classes.jar ou libs/*.jar:")) throw error
                aarFile.delete()
                mavenDownloader.download(repo, androidVariant, "aar", aarFile)
                AarClassesJarExtractor.extractClassesJar(aarFile, finalJar)
            }
            if (!finalJar.isFile || finalJar.length() == 0L) {
                finalJar.delete()
                throw BuildEngineException("O AAR não produziu um JAR válido: ${coordinate.group}:${coordinate.artifact}:${coordinate.version}.")
            }
        } finally {
            aarFile.delete()
            java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}-aar").deleteRecursively()
        }
    }
}
