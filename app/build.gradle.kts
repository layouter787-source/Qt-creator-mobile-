import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.io.IOException

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---------------------------------------------------------------------------------------------
// Kotlin embutido no APK.
//
// O app compila projetos Kotlin no proprio aparelho, e antes baixava o compilador (~85 MB) e as
// bibliotecas Compose em tempo de execucao - com falhas de rede e AARs incompletos. Agora o build
// baixa tudo UMA vez (na CI/maquina de build), valida e coloca nos assets do APK; no aparelho
// a instalacao e so uma copia verificada por SHA-256 (BundledKotlinInstaller), sem rede.
//
// A lista de bibliotecas deve ficar igual a ComposeMaterial3Artifacts (build-engine). Se divergir,
// o app percebe (BundledKotlin.isAvailable) e usa o instalador por rede como reserva.
// ---------------------------------------------------------------------------------------------

abstract class BundleKotlinToolchain : DefaultTask() {
    @get:Input
    abstract val kotlinVersion: Property<String>

    /** Linhas `grupo:artefato:versao:jar|aar:central|google`. */
    @get:Input
    abstract val libraries: ListProperty<String>

    /** Cache dos downloads; reutilizado entre as variantes debug e release. */
    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun bundle() {
        val version = kotlinVersion.get()
        val assetsRoot = outputDir.get().asFile
        val root = File(assetsRoot, "kotlin-toolchain")
        root.deleteRecursively()
        File(root, "compose-libs").mkdirs()
        val cache = cacheDir.get().asFile
        cache.mkdirs()
        val checksums = StringBuilder()

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun record(file: File, assetPath: String) {
            checksums.append(sha256(file)).append("  ").append(file.length()).append("  ").append(assetPath).append('\n')
        }

        fun download(url: String, target: File) {
            if (target.isFile && target.length() > 0L) return
            var failure: Exception? = null
            for (attempt in 1..4) {
                try {
                    val partial = File(target.parentFile, target.name + ".part")
                    val connection = URI(url).toURL().openConnection() as HttpURLConnection
                    connection.connectTimeout = 30_000
                    connection.readTimeout = 120_000
                    connection.instanceFollowRedirects = true
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    connection.inputStream.use { input -> partial.outputStream().use { output -> input.copyTo(output) } }
                    if (partial.length() == 0L) throw IOException("arquivo vazio")
                    Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    return
                } catch (error: Exception) {
                    failure = error
                    Thread.sleep(2_000L * attempt)
                }
            }
            throw GradleException("Nao foi possivel baixar $url para embutir o Kotlin no APK: ${failure?.message}", failure)
        }

        // 1) Distribuicao oficial do compilador.
        val archiveName = "kotlin-compiler-$version.zip"
        val archiveCache = File(cache, archiveName)
        download("https://github.com/JetBrains/kotlin/releases/download/v$version/$archiveName", archiveCache)
        ZipFile(archiveCache).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            val required = listOf("kotlinc/lib/kotlin-compiler.jar", "kotlinc/lib/kotlin-preloader.jar")
            val missing = required.filterNot { it in names }
            if (missing.isNotEmpty()) {
                archiveCache.delete()
                throw GradleException("$archiveName nao tem ${missing.joinToString()}; download corrompido ou layout novo.")
            }
        }
        val archiveTarget = File(root, archiveName)
        Files.copy(archiveCache.toPath(), archiveTarget.toPath(), StandardCopyOption.REPLACE_EXISTING)
        record(archiveTarget, "kotlin-toolchain/$archiveName")

        // 2) Bibliotecas: jar copiado; aar -> classes.jar (falha ALTO se o AAR nao tiver classes).
        for (spec in libraries.get()) {
            val (group, artifact, libVersion, packaging, repository) = spec.split(":").let { parts ->
                require(parts.size == 5) { "Especificacao invalida: $spec" }
                parts
            }
            val base = if (repository == "google") "https://dl.google.com/dl/android/maven2" else "https://repo.maven.apache.org/maven2"
            val url = "$base/${group.replace('.', '/')}/$artifact/$libVersion/$artifact-$libVersion.$packaging"
            val cached = File(cache, "$artifact-$libVersion.$packaging")
            download(url, cached)
            val target = File(root, "compose-libs/$artifact-$libVersion.jar")
            if (packaging == "jar") {
                Files.copy(cached.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } else {
                ZipFile(cached).use { zip ->
                    val entry = zip.getEntry("classes.jar")
                    if (entry == null) {
                        val found = zip.entries().asSequence().map { it.name }.take(25).toList()
                        cached.delete()
                        throw GradleException("O AAR $artifact-$libVersion.aar nao tem classes.jar (entradas: $found).")
                    }
                    zip.getInputStream(entry).use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                }
            }
            record(target, "kotlin-toolchain/compose-libs/${target.name}")
        }

        File(root, "SHA256SUMS").writeText(checksums.toString())
    }
}

val bundledKotlinVersion = "2.5.0"
val bundledKotlinLibraries = listOf(
    "org.jetbrains.kotlin:kotlin-compose-compiler-plugin-embeddable:$bundledKotlinVersion:jar:central",
    "org.jetbrains.kotlin:kotlin-stdlib:$bundledKotlinVersion:jar:central",
    "androidx.annotation:annotation-jvm:1.9.1:jar:google",
    "androidx.collection:collection-jvm:1.5.0:jar:google",
    "androidx.compose.runtime:runtime-android:1.12.0:aar:google",
    "androidx.compose.ui:ui-android:1.12.0:aar:google",
    "androidx.compose.ui:ui-graphics-android:1.12.0:aar:google",
    "androidx.compose.ui:ui-unit-android:1.12.0:aar:google",
    "androidx.compose.ui:ui-text-android:1.12.0:aar:google",
    "androidx.compose.foundation:foundation-android:1.12.0:aar:google",
    "androidx.compose.foundation:foundation-layout-android:1.12.0:aar:google",
    "androidx.compose.animation:animation-android:1.12.0:aar:google",
    "androidx.compose.material3:material3-android:1.4.0:aar:google",
    "androidx.compose.material:material-ripple-android:1.12.0:aar:google",
    "androidx.compose.material:material-icons-core-android:1.7.8:aar:google",
    "androidx.activity:activity-compose:1.13.0:aar:google",
    "androidx.activity:activity:1.13.0:aar:google",
    "androidx.lifecycle:lifecycle-runtime-android:2.10.0:aar:google",
    "androidx.lifecycle:lifecycle-common-jvm:2.10.0:jar:google",
)

androidComponents {
    onVariants { variant ->
        val bundleTask = tasks.register<BundleKotlinToolchain>(
            "bundle" + variant.name.replaceFirstChar { it.uppercase() } + "KotlinToolchain",
        ) {
            kotlinVersion.set(bundledKotlinVersion)
            libraries.set(bundledKotlinLibraries)
            cacheDir.set(rootProject.layout.projectDirectory.dir(".gradle/bundled-toolchains"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(bundleTask, BundleKotlinToolchain::outputDir)
    }
}

// A chave nunca fica no repositório. Os valores são fornecidos por Gradle properties
// (localmente) ou pelos GitHub Actions Secrets (CI).
val releaseStoreFile = providers.gradleProperty("RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.gradleProperty("RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.gradleProperty("RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.gradleProperty("RELEASE_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

// O compilador CLI Kotlin fica dentro do APK; plugin Compose e bibliotecas do projeto continuam
// opcionais e são transferidos pelo instalador quando o utilizador ativa Kotlin.
// Atualizar junto com ComposeMaterial3Artifacts.KOTLIN_VERSION e rever o hash do release oficial.
val bundledKotlinCompilerVersion = "2.5.0"
val bundledKotlinCompilerSha256 = "eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27"
val bundledKotlinAssets = layout.buildDirectory.dir("generated/bundled-kotlin-assets")
val bundledKotlinCompiler = bundledKotlinAssets.map {
    it.file("bundled-toolchains/kotlin-compiler-$bundledKotlinCompilerVersion.zip")
}
val bundledKotlinCompilerCache = rootProject.layout.projectDirectory.file(
    ".gradle/bundled-toolchains/kotlin-compiler-$bundledKotlinCompilerVersion.zip",
)

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
}

val prepareBundledKotlinCompiler by tasks.registering {
    val output = bundledKotlinCompiler.get().asFile
    inputs.property("compilerVersion", bundledKotlinCompilerVersion)
    inputs.property("compilerSha256", bundledKotlinCompilerSha256)
    outputs.file(output)
    outputs.upToDateWhen { output.isFile && sha256Of(output) == bundledKotlinCompilerSha256 }

    doLast {
        if (output.isFile && sha256Of(output) == bundledKotlinCompilerSha256) return@doLast
        val archiveCache = bundledKotlinCompilerCache.asFile
        archiveCache.parentFile.mkdirs()
        if (archiveCache.isFile && sha256Of(archiveCache) == bundledKotlinCompilerSha256) {
            output.parentFile.mkdirs()
            Files.copy(archiveCache.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return@doLast
        }
        val temporary = File(archiveCache.parentFile, archiveCache.name + ".part")
        output.parentFile.mkdirs()
        temporary.delete()
        val url = "https://github.com/JetBrains/kotlin/releases/download/v$bundledKotlinCompilerVersion/kotlin-compiler-$bundledKotlinCompilerVersion.zip"
        val connection = URI(url).toURL().openConnection().apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            connection.getInputStream().use { input ->
                temporary.outputStream().buffered().use { destination -> input.copyTo(destination, 64 * 1024) }
            }
            val actualSha256 = sha256Of(temporary)
            if (actualSha256 != bundledKotlinCompilerSha256) {
                throw GradleException(
                    "SHA-256 inválido para o compilador Kotlin $bundledKotlinCompilerVersion: $actualSha256"
                )
            }
            try {
                Files.move(
                    temporary.toPath(), archiveCache.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(), archiveCache.toPath(), StandardCopyOption.REPLACE_EXISTING,
                )
            }
            Files.copy(archiveCache.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            (connection as? HttpURLConnection)?.disconnect()
        }
    }
}

tasks.withType<BundleKotlinToolchain>().configureEach {
    dependsOn(prepareBundledKotlinCompiler)
}

android {
    // O codigo continua nos pacotes com.amatchstudio.code.*; so o applicationId e curto.
    namespace = "com.amatchstudio.code"
    compileSdk = 36

    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++20"
            }
        }
        // IMPORTANTE: precisa ter NO MAXIMO 10 caracteres. Os binarios do clang (Termux) tem
        // o caminho "/data/data/com.termux/files/usr" (31 caracteres) gravado dentro deles, e so
        // podem ser corrigidos para um caminho que caiba nesse espaco:
        // "/data/data/<applicationId>/files/usr" = 21 + tamanho do id <= 31. Ver docs/PREFIX_ALIAS.md.
        applicationId = "com.amatch"
        minSdk = 26

        // IMPORTANTE: precisa ser 28. Desde o Android 10 (API 29), apps com targetSdk >= 29 NAO
        // podem executar arquivos da propria pasta de dados - e o clang, o aapt2 e o java baixados
        // moram la. Com 28 a execucao e permitida (e o que o Termux e a AndroidIDE fazem).
        // Consequencia: o app nao pode ser publicado na Play Store. Ver docs/EXECUTION_MODEL.md.
        targetSdk = 28
        versionCode = 1
        versionName = "0.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseStoreFile))
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            // Sem credenciais, o Gradle pode compilar localmente um release nao assinado.
            // O workflow de release valida os quatro secrets antes de iniciar a compilacao.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    // O Kotlin embutido (zip + jars) ja vem compactado: guardar sem recompressao deixa a
    // instalacao no aparelho (copia dos assets) rapida.
    androidResources {
        noCompress += listOf("zip", "jar")
    }
    sourceSets.getByName("main").assets.srcDir(bundledKotlinAssets)

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // A API 28 e uma restricao intencional do modelo atual de execucao das toolchains.
    // Desativamos apenas este aviso do Lint para permitir gerar builds Release para instalacao
    // direta. Isto NAO torna o app elegivel para publicacao na Google Play.
    lint {
        disable += "ExpiredTargetSdkVersion"
    }

    // Varias bibliotecas do build-engine (commons-compress, xz, json, snakeyaml) trazem os
    // mesmos arquivos de licenca em META-INF; sem excluir, o AGP falha com "2 files found
    // with path 'META-INF/...'" ao juntar os recursos Java.
    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/*.md",
                "META-INF/versions/**",
            )
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareBundledKotlinCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":build-engine"))
    implementation(project(":ai-client"))
    implementation(project(":iui-core"))
    implementation(project(":native-core"))

    // Editor de código nativo do AMATCH STUDIO CODE; sem dependência de editor de terceiros.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.connectbot:termlib:0.0.36")
    // Extract the official Claude Code and Alpine musl archives in the app-private runtime.
    implementation("org.apache.commons:commons-compress:1.26.2")
    // PDF text extraction for local document analysis (no upload to third-party parser).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("org.json:json:20240303")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") {
        // PDFBox Android pulls legacy jdk15to18 artifacts. build-engine already exposes
        // the matching jdk18on line used by the APK signing pipeline; keep one BC family.
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
        exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
        exclude(group = "org.bouncycastle", module = "bcutil-jdk15to18")
    }
}
