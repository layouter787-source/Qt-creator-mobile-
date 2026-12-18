package com.amatchstudio.code.buildengine

import java.io.File
import java.io.InputStream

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
    /** Mantida alinhada com implementation(platform(...)) em app/build.gradle.kts. */
    const val COMPOSE_BOM_VERSION = "2025.12.01"
    const val COMPOSE_VERSION = "1.10.0"
    const val COMPOSE_ICONS_VERSION = "1.7.8"
    const val MATERIAL3_VERSION = "1.4.0"
    const val ACTIVITY_COMPOSE_VERSION = "1.12.2"
    const val LIFECYCLE_VERSION = "2.10.0"

    /** (coordenada, "aar" ou "jar", repositorio) */
    val artifacts: List<Triple<MavenCoordinate, String, String>> = listOf(
        Triple(MavenCoordinate("org.jetbrains.kotlin", "kotlin-stdlib", KOTLIN_VERSION), "jar", MavenArtifactDownloader.MAVEN_CENTRAL),
        Triple(MavenCoordinate("androidx.annotation", "annotation-jvm", ANDROIDX_ANNOTATION_VERSION), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.collection", "collection-jvm", ANDROIDX_COLLECTION_VERSION), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.runtime", "runtime-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-graphics-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-unit-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-text-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.foundation", "foundation-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.foundation", "foundation-layout-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.animation", "animation-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material3", "material3-android", MATERIAL3_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material", "material-ripple-android", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material", "material-icons-core-android", COMPOSE_ICONS_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.activity", "activity-compose", ACTIVITY_COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.activity", "activity", ACTIVITY_COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-runtime-android", LIFECYCLE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-common-jvm", LIFECYCLE_VERSION), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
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
    private val bundledCompilerArchive: (() -> InputStream)? = null,
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
) : ToolchainInstaller {

    override fun install(installRootDir: java.io.File) {
        stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
        val dependencyCount = 1 + ComposeMaterial3Artifacts.artifacts.size
        val totalProgressSteps = dependencyCount + 1 // compiler distribution plus Compose dependencies
        val progressUnit = 1_000_000L
        fun reportStep(step: Int, progress: DownloadProgress) {
            val fraction = progress.fraction.coerceIn(0f, 1f)
            val completed = step.toLong() * progressUnit + (fraction * progressUnit).toLong()
            progressListener.onProgress(DownloadProgress(completed, totalProgressSteps.toLong() * progressUnit))
        }
        val bundledArchive = bundledCompilerArchive
        if (bundledArchive != null) {
            stageListener.onStageChanged(ToolchainStage.EXTRACTING)
            val archiveDirectory = installRootDir.absoluteFile.parentFile ?: installRootDir.absoluteFile
            archiveDirectory.mkdirs()
            val temporaryArchive = File.createTempFile("kotlin-compiler-", ".zip", archiveDirectory)
            try {
                bundledArchive().use { input ->
                    temporaryArchive.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                ZipArchiveExtractor().extract(temporaryArchive, installRootDir)
            } finally {
                temporaryArchive.delete()
            }
            DirectoryFlattener.flattenSingleRoot(installRootDir)
            reportStep(0, DownloadProgress(1L, 1L))
        } else {
            val kotlincUrl = releaseResolver.resolveLatestAssetUrlAny(
                owner = "JetBrains", repo = "kotlin",
                assetNameFragments = listOf("kotlin-compiler-${ComposeMaterial3Artifacts.KOTLIN_VERSION}.zip"),
            )
            RemoteToolchainInstaller(
                downloadUrl = kotlincUrl,
                downloader = downloader,
                extractor = ArchiveExtractors.forUrl(kotlincUrl),
                flattenAfterExtract = true,
                progressListener = DownloadProgressListener { reportStep(0, it) },
                stageListener = stageListener,
            ).install(installRootDir)
        }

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

        val libsDir = java.io.File(installRootDir, "compose-libs")
        libsDir.mkdirs()

        val dependencies = listOf(
            Triple(ComposeMaterial3Artifacts.composeCompilerPlugin, "jar", MavenArtifactDownloader.MAVEN_CENTRAL),
        ) + ComposeMaterial3Artifacts.artifacts
        stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
        dependencies.forEachIndexed { index, (coordinate, packaging, repo) ->
            val step = index + 1
            stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
            val artifactProgress = DownloadProgressListener { reportStep(step, it) }
            downloadJarInto(libsDir, coordinate, packaging, repo, artifactProgress)
            reportStep(step, DownloadProgress(1L, 1L))
        }
        java.io.File(installRootDir, ".kotlin-version").writeText(ComposeMaterial3Artifacts.KOTLIN_VERSION)
        java.io.File(installRootDir, ".compose-bom-version").writeText(ComposeMaterial3Artifacts.COMPOSE_BOM_VERSION)
    }

    private fun downloadJarInto(
        libsDir: java.io.File,
        coordinate: MavenCoordinate,
        packaging: String,
        repo: String,
        progressListener: DownloadProgressListener,
    ) {
        val finalJar = java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}.jar")
        if (finalJar.exists()) return

        if (packaging == "jar") {
            mavenDownloader.download(repo, coordinate, "jar", finalJar, progressListener)
        } else {
            val aarFile = java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}.aar.tmp")
            var extracted = false
            try {
                mavenDownloader.download(repo, coordinate, "aar", aarFile, progressListener)
                stageListener.onStageChanged(ToolchainStage.EXTRACTING)
                AarClassesJarExtractor.extractClassesJar(aarFile, finalJar)
                extracted = true
            } finally {
                if (extracted) aarFile.delete()
            }
        }
    }
}
