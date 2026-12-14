package com.qtcreatormobile.buildengine

/**
 * Conjunto curado das dependencias AndroidX usadas pelo compilador Kotlin
 * instalado no dispositivo. As versoes estao alinhadas com o projeto host:
 * Kotlin 2.5.0, Compose BOM estavel 2026.12.00 e Activity/Lifecycle atuais.
 *
 * Esta lista NAO e um resolvedor Maven transitivo completo. So inclui os
 * modulos necessarios para os templates Compose actualmente suportados.
 */
object ComposeMaterial3Artifacts {
    const val KOTLIN_VERSION = "2.5.0"
    const val COMPOSE_VERSION = "1.13.1"
    // Material Icons has an independent release line; it does not follow Compose UI.
    const val MATERIAL_ICONS_VERSION = "1.7.8"
    const val MATERIAL3_VERSION = "1.5.0"
    const val ACTIVITY_VERSION = "1.13.0"
    const val LIFECYCLE_VERSION = "2.11.1"

    private const val ANDROIDX_ANNOTATION_VERSION = "1.11.0"
    private const val ANDROIDX_COLLECTION_VERSION = "1.7.0"

    /** (coordenada, "aar" ou "jar", repositorio) */
    val artifacts: List<Triple<MavenCoordinate, String, String>> = listOf(
        Triple(
            MavenCoordinate("org.jetbrains.kotlin", "kotlin-stdlib", KOTLIN_VERSION),
            "jar",
            MavenArtifactDownloader.MAVEN_CENTRAL,
        ),
        Triple(
            MavenCoordinate("androidx.annotation", "annotation-jvm", ANDROIDX_ANNOTATION_VERSION),
            "jar",
            MavenArtifactDownloader.MAVEN_CENTRAL,
        ),
        Triple(
            MavenCoordinate("androidx.collection", "collection-jvm", ANDROIDX_COLLECTION_VERSION),
            "jar",
            MavenArtifactDownloader.MAVEN_CENTRAL,
        ),

        Triple(MavenCoordinate("androidx.compose.runtime", "runtime", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-graphics", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-unit", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.ui", "ui-text", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.foundation", "foundation", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.foundation", "foundation-layout", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.animation", "animation", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material", "material-ripple", COMPOSE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material", "material-icons-core", MATERIAL_ICONS_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.compose.material3", "material3", MATERIAL3_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),

        Triple(MavenCoordinate("androidx.activity", "activity-compose", ACTIVITY_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.activity", "activity", ACTIVITY_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-runtime", LIFECYCLE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-common", LIFECYCLE_VERSION), "jar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-runtime-compose", LIFECYCLE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-viewmodel", LIFECYCLE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
        Triple(MavenCoordinate("androidx.lifecycle", "lifecycle-viewmodel-compose", LIFECYCLE_VERSION), "aar", MavenArtifactDownloader.GOOGLE_MAVEN),
    )

    /** O plugin Compose tem obrigatoriamente a mesma versao do compilador Kotlin. */
    val composeCompilerPlugin = MavenCoordinate(
        "org.jetbrains.kotlin",
        "kotlin-compose-compiler-plugin-embeddable",
        KOTLIN_VERSION,
    )
}

/**
 * Instala kotlinc, o plugin Compose e as bibliotecas AndroidX seleccionadas
 * dentro de toolchain/kotlin/.
 */
class KotlinInstaller(
    private val releaseResolver: GitHubReleaseResolver = GitHubReleaseResolver(),
    private val mavenDownloader: MavenArtifactDownloader = MavenArtifactDownloader(),
    private val downloader: Downloader = HttpDownloader(),
    private val progressListener: DownloadProgressListener = DownloadProgressListener {},
    private val stageListener: ToolchainStageListener = ToolchainStageListener {},
    private val includeComposeDependencies: Boolean = true,
) : ToolchainInstaller {

    override fun install(installRootDir: java.io.File) {
        stageListener.onStageChanged(ToolchainStage.DOWNLOADING)
        val kotlinVersion = ComposeMaterial3Artifacts.KOTLIN_VERSION
        // Prefer the distribution bundled in the APK. Remote installation is
        // retained only as a fallback for older installations.
        if (!java.io.File(installRootDir, "bin/kotlinc").isFile) {
            val kotlincUrl = releaseResolver.resolveReleaseAssetUrl(
                owner = "JetBrains",
                repo = "kotlin",
                tag = "v$kotlinVersion",
                assetName = "kotlin-compiler-$kotlinVersion.zip",
            )
            RemoteToolchainInstaller(
                downloadUrl = kotlincUrl,
                downloader = downloader,
                extractor = ArchiveExtractors.forUrl(kotlincUrl),
                flattenAfterExtract = true,
                progressListener = progressListener,
                stageListener = stageListener,
            ).install(installRootDir)
        }
        stageListener.onStageChanged(ToolchainStage.EXTRACTING)
        val libsDir = java.io.File(installRootDir, "compose-libs")
        libsDir.mkdirs()

        if (includeComposeDependencies) {
            downloadJarInto(
                libsDir,
                ComposeMaterial3Artifacts.composeCompilerPlugin,
                "jar",
                MavenArtifactDownloader.MAVEN_CENTRAL,
            )
        }
        val artifacts = if (includeComposeDependencies) ComposeMaterial3Artifacts.artifacts
        else ComposeMaterial3Artifacts.artifacts.filter { it.first.artifact == "kotlin-stdlib" }
        artifacts.forEachIndexed { index, (coordinate, packaging, repository) ->
            downloadJarInto(libsDir, coordinate, packaging, repository)
            progressListener.onProgress(DownloadProgress((index + 1).toLong(), artifacts.size.toLong()))
        }
    }

    private fun downloadJarInto(
        libsDir: java.io.File,
        coordinate: MavenCoordinate,
        packaging: String,
        repository: String,
    ) {
        val finalJar = java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}.jar")
        if (finalJar.isFile && finalJar.length() > 0L) return

        if (packaging == "jar") {
            mavenDownloader.download(repository, coordinate, "jar", finalJar)
            return
        }

        val aarFile = java.io.File(libsDir, "${coordinate.artifact}-${coordinate.version}.aar.tmp")
        var extracted = false
        try {
            mavenDownloader.download(repository, coordinate, "aar", aarFile)
            AarClassesJarExtractor.extractClassesJar(aarFile, finalJar)
            extracted = true
        } finally {
            if (extracted) aarFile.delete()
        }
    }
}
