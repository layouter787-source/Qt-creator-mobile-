import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * Põe dentro do APK o Kotlin completo: a distribuição oficial do compilador (com os plugins Compose,
 * serialization e parcelize) e as bibliotecas Compose/AndroidX/kotlinx. Quem escolhe e resolve é o
 * próprio :build-engine (KotlinLibraries), com o mesmo código que corre depois no aparelho.
 */
abstract class BundleKotlinToolchain @Inject constructor(private val processes: ExecOperations) : DefaultTask() {
    @get:Classpath
    abstract val generatorClasspath: ConfigurableFileCollection

    /** Plataforma com que o D8 converte as bibliotecas para DEX. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val bootClasspath: ListProperty<RegularFile>

    /** Hash do release oficial do compilador; rever ao mudar a versão. */
    @get:Input
    abstract val compilerSha256: Property<String>

    /** Transferências reutilizadas entre as variantes debug e release. */
    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun bundle() {
        processes.javaexec {
            classpath = generatorClasspath
            mainClass.set("com.amatchstudio.code.buildengine.KotlinBundleGenerator")
            args(outputDir.get().asFile.path, cacheDir.get().asFile.path, compilerSha256.get(), bootClasspath.get().first().asFile.path)
            // Proxy e certificados configurados para o Gradle valem também para este processo.
            System.getProperties().stringPropertyNames()
                .filter { it.startsWith("http.") || it.startsWith("https.") || it.startsWith("javax.net.ssl.") }
                .forEach { systemProperty(it, System.getProperty(it)) }
        }
    }
}

val kotlinBundleGenerator: Configuration by configurations.creating {
    isCanBeConsumed = false
    attributes { attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME)) }
}

androidComponents {
    onVariants { variant ->
        val bundleTask = tasks.register<BundleKotlinToolchain>(
            "bundle" + variant.name.replaceFirstChar { it.uppercase() } + "KotlinToolchain",
        ) {
            generatorClasspath.from(kotlinBundleGenerator)
            bootClasspath.set(sdkComponents.bootClasspath)
            compilerSha256.set("eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27")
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
        // Identificador público da OAuth App do GitHub (não é um segredo). Sem ele, a conta liga-se com um token.
        resValue("string", "github_client_id", providers.gradleProperty("GITHUB_OAUTH_CLIENT_ID").getOrElse(""))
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
            // Retira o código e os recursos que a app não usa, e deixa a interface mais rápida.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sem credenciais, o Gradle pode compilar localmente um release nao assinado.
            // O workflow de release valida os quatro secrets antes de iniciar a compilacao.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // O mapa do Compose só serve para nomes encurtados, que não usamos, e o gerador não lê bibliotecas com classes de Java 25.
    composeCompiler.includeComposeMappingFile.set(false)

    buildFeatures {
        compose = true
    }

    // O Kotlin embutido (zip + jars) ja vem compactado: guardar sem recompressao deixa a
    // instalacao no aparelho (copia dos assets) rapida.
    androidResources {
        noCompress += listOf("zip", "jar", "aar")
    }

    // As bibliotecas nativas vão comprimidas: o tradutor traz cerca de 45 MB nas três arquiteturas e só uma é usada em cada aparelho.
    packaging {
        jniLibs.useLegacyPackaging = true
    }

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

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// O Android já traz org.json, e é essa que corre. Com a cópia dos módulos JVM no APK, o R8 misturava as duas e a app fechava ao abrir.
configurations.matching { it.name == "debugRuntimeClasspath" || it.name == "releaseRuntimeClasspath" }.configureEach {
    exclude(group = "org.json", module = "json")
}

dependencies {
    kotlinBundleGenerator(project(":build-engine"))
    kotlinBundleGenerator("com.android.tools:r8:9.6.3")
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
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Extract the official Claude Code and Alpine musl archives in the app-private runtime.
    // Tradução da interface no aparelho, para os idiomas que não vêm na app.
    implementation("com.google.mlkit:translate:17.0.3")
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
