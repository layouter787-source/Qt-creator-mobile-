import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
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

// Official JetBrains Kotlin 2.5.0 standalone compiler, embedded in the APK.
val embeddedKotlinVersion = "2.5.0"
val embeddedKotlinSha256 = "eed3e0c994d7588d27f74e80c5623a97118006d78ed2c5bb756af97903815a27"
val embeddedKotlinAssetsDir = layout.buildDirectory.dir("generated/embedded-kotlin-assets")
val embeddedKotlinAsset = embeddedKotlinAssetsDir.map {
    it.file("toolchains/kotlin-compiler-" + embeddedKotlinVersion + ".zip")
}
val prepareEmbeddedKotlinCompiler = tasks.register("prepareEmbeddedKotlinCompiler") {
    outputs.file(embeddedKotlinAsset)
    doLast {
        val destination = embeddedKotlinAsset.get().asFile
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    digest.update(buffer, 0, size)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        if (!destination.isFile || sha256(destination) != embeddedKotlinSha256) {
            destination.parentFile.mkdirs()
            val partial = File(destination.parentFile, destination.name + ".part")
            partial.delete()
            val connection = URL(
                "https://github.com/JetBrains/kotlin/releases/download/v" +
                    embeddedKotlinVersion + "/kotlin-compiler-" + embeddedKotlinVersion + ".zip"
            ).openConnection() as HttpURLConnection
            connection.connectTimeout = 30_000
            connection.readTimeout = 240_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "QtCreatorMobile-embedded-toolchain")
            try {
                check(connection.responseCode in 200..299) {
                    "Download do Kotlin compiler falhou: HTTP " + connection.responseCode
                }
                connection.inputStream.use { input ->
                    partial.outputStream().buffered().use { output -> input.copyTo(output) }
                }
            } finally {
                connection.disconnect()
            }
            check(sha256(partial) == embeddedKotlinSha256) {
                "SHA-256 do Kotlin compiler nao corresponde ao release oficial."
            }
            Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

android {
    ndkVersion = "30.0.16248370"

    // O codigo continua nos pacotes com.qtcreatormobile.app.*; so o applicationId e curto.
    namespace = "com.qtcreatormobile.app"
    // Compose BOM 2026.12.00 e AndroidX atuais exigem as APIs do Android 17 QPR2.
    // compileSdk pode avançar sem alterar o comportamento de runtime do targetSdk = 28.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17")
            }
        }
        // IMPORTANTE: precisa ter NO MAXIMO 10 caracteres. Os binarios do clang (Termux) tem
        // o caminho "/data/data/com.termux/files/usr" (31 caracteres) gravado dentro deles, e so
        // podem ser corrigidos para um caminho que caiba nesse espaco:
        // "/data/data/<applicationId>/files/usr" = 21 + tamanho do id <= 31. Ver docs/PREFIX_ALIAS.md.
        applicationId = "com.qtcm"
        minSdk = 26

        // IMPORTANTE: precisa ser 28. Desde o Android 10 (API 29), apps com targetSdk >= 29 NAO
        // podem executar arquivos da propria pasta de dados - e o clang, o aapt2 e o java baixados
        // moram la. Com 28 a execucao e permitida (e o que o Termux e a AndroidIDE fazem).
        // Consequencia: o app nao pode ser publicado na Play Store. Ver docs/EXECUTION_MODEL.md.
        targetSdk = 28
        versionCode = 1
        versionName = "0.0.1"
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

    sourceSets.getByName("main").assets.srcDir(embeddedKotlinAssetsDir.get().asFile)
    androidResources { noCompress += "zip" }

    buildFeatures {
        compose = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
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

dependencies {
    implementation(project(":build-engine"))
    implementation(project(":ai-client"))

    // Sora Editor 0.24.4 mantém os pacotes io.github.rosemoe.sora usados pelo wrapper atual.
    implementation(platform("io.github.rosemoe:editor-bom:0.24.4"))
    implementation("io.github.rosemoe:editor")
    implementation("io.github.rosemoe:language-textmate")
    // Native Oniguruma: closer VS Code regex compatibility and lower allocation pressure.
    implementation("io.github.rosemoe:oniguruma-native")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    // Compose BOM estável de dezembro de 2026: Compose UI/Foundation 1.13.1 e Material 3 1.5.0.
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}


val verifyTextMateGrammars = tasks.register("verifyTextMateGrammars") {
    val textMateDir = layout.projectDirectory.dir("src/main/assets/textmate")
    inputs.dir(textMateDir)
    doLast {
        val root = textMateDir.asFile
        val assetRoot = root.parentFile
        val parser = groovy.json.JsonSlurper()
        val manifest = parser.parse(File(root, "languages.json")) as? Map<*, *>
            ?: error("TextMate languages.json must contain a JSON object.")
        val languages = manifest["languages"] as? List<*>
            ?: error("TextMate languages.json is missing its languages array.")
        val names = mutableSetOf<String>()
        languages.forEach { raw ->
            val entry = raw as? Map<*, *> ?: error("Invalid TextMate language entry.")
            val name = entry["name"] as? String ?: error("TextMate language entry has no name.")
            require(names.add(name)) { "Duplicate TextMate language name: $name" }
            val grammarPath = entry["grammar"] as? String ?: error("TextMate language $name has no grammar path.")
            require(grammarPath.startsWith("textmate/")) { "Invalid TextMate grammar path for $name: $grammarPath" }
            val grammarFile = File(assetRoot, grammarPath)
            require(grammarFile.isFile) { "Missing TextMate grammar for $name: $grammarPath" }
            val grammar = parser.parse(grammarFile) as? Map<*, *>
                ?: error("TextMate grammar is not a JSON object: $grammarPath")
            val declaredScope = entry["scopeName"] as? String
            require(!declaredScope.isNullOrBlank() && grammar["scopeName"] == declaredScope) {
                "TextMate scope mismatch for $name in $grammarPath"
            }
            val repository = grammar["repository"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
            fun validatePatterns(node: Any?, location: String) {
                when (node) {
                    is Map<*, *> -> {
                        val patterns = node["patterns"]
                        if (patterns != null) {
                            val list = patterns as? List<*>
                                ?: error("$location.patterns must be an array.")
                            list.forEachIndexed { index, rawPattern ->
                                val pattern = rawPattern as? Map<*, *>
                                    ?: error("$location.patterns[$index] must be a TextMate pattern object.")
                                val include = pattern["include"] as? String
                                if (include != null && include.startsWith("#")) {
                                    require(repository.containsKey(include.removePrefix("#"))) {
                                        "Unresolved TextMate include $include in $grammarPath"
                                    }
                                }
                            }
                        }
                        node.forEach { (key, value) -> validatePatterns(value, "$location.$key") }
                    }
                    is List<*> -> node.forEachIndexed { index, value -> validatePatterns(value, "$location[$index]") }
                }
            }
            validatePatterns(grammar, name)
        }
        logger.lifecycle("Validated ${languages.size} TextMate grammars: ${names.sorted().joinToString()}")
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareEmbeddedKotlinCompiler, verifyTextMateGrammars)
}
