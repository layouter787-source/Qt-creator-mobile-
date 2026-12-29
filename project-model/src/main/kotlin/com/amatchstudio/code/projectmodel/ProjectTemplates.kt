package com.amatchstudio.code.projectmodel

import java.io.File

/** Um modelo de projeto que o usuario pode escolher ao criar um projeto novo. */
data class ProjectTemplate(
    val id: String,
    val title: String,
    val description: String,
    val languages: List<String>,
)

/** Regras de nome de projeto e de pacote Android. */
object ProjectNames {
    /** O nome que se vê no telemóvel: qualquer alfabeto, com espaços. Fica de fora o que estragaria o YAML ou o CMake. */
    private val PROJECT_NAME = Regex("[\\p{L}\\p{N}](?:[\\p{L}\\p{M}\\p{N} _.+&!-]{0,48}[\\p{L}\\p{M}\\p{N}_.+!-])?")
    private val PLAIN = Regex("[A-Za-z][A-Za-z0-9_-]*")
    private val PACKAGE = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")
    private val RESERVED = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
        "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
        "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
        "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
        "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
        "volatile", "while", "true", "false", "null",
    )

    fun isValidProjectName(name: String): Boolean = PROJECT_NAME.matches(name)

    /** "  AMATCH   AI " -> "AMATCH AI". */
    fun cleanProjectName(name: String): String = name.trim().replace(Regex("\\s+"), " ")

    /** A pasta não leva espaços nem acentos: há ferramentas de linha de comandos que não os aguentam. "AMATCH AI" -> "AMATCH-AI". */
    fun folderName(name: String): String =
        java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifEmpty { "app" }

    internal fun yamlName(name: String): String = if (PLAIN.matches(name) && name.lowercase() !in setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n")) name else "\"$name\""

    fun isValidPackage(packageName: String): Boolean =
        PACKAGE.matches(packageName) && packageName.split('.').none { it in RESERVED }

    /** Sugere um pacote a partir do nome do projeto (ex.: "Meu-App" -> "com.amatch.meuapp"). */
    fun suggestPackage(projectName: String): String {
        val tail = projectName.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "app" }
        val segment = if (tail.first().isDigit()) "app$tail" else tail
        val candidate = "com.amatch.$segment"
        return if (isValidPackage(candidate)) candidate else "com.amatch.app"
    }
}

/**
 * Cria projetos novos a partir de modelos. Todo projeto tem um unico target chamado `app`
 * (a biblioteca nativa se chama `libapp.so`).
 */
object ProjectTemplates {
    const val CPP_NATIVE = "cpp-native"
    const val JAVA_CPP = "java-cpp"
    const val KOTLIN_CPP = "kotlin-cpp"
    const val KOTLIN_JAVA_CPP = "kotlin-java-cpp"
    const val JAVA = "java"
    const val KOTLIN = "kotlin"
    const val COMPOSE = "kotlin-compose"

    /** Níveis oferecidos pelo formulário e aceitos pelo compilador atual do AMATCH STUDIO CODE. */
    val supportedMinSdkLevels = (AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK).toList()
    val supportedTargetSdkLevels = (AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK).toList()

    val all: List<ProjectTemplate> = listOf(
        ProjectTemplate(COMPOSE, "Kotlin + Jetpack Compose", "App moderna em Kotlin com Jetpack Compose e Material 3.", listOf("Kotlin", "Compose")),
        ProjectTemplate(CPP_NATIVE, "C/C++ Native + CMake", "Aplicativo Android nativo em C++ com CMakeLists.txt e NDK.", listOf("C++")),
        ProjectTemplate(JAVA_CPP, "Java + C/C++ + CMake", "Activity Java chamando uma biblioteca C++ via JNI e CMake.", listOf("Java", "C++")),
        ProjectTemplate(KOTLIN_CPP, "Kotlin + C/C++ + CMake", "Activity Kotlin chamando uma biblioteca C++ via JNI e CMake.", listOf("Kotlin", "C++")),
        ProjectTemplate(KOTLIN_JAVA_CPP, "Kotlin + Java + C/C++ + CMake", "Projeto misto com Kotlin, Java, JNI e CMake.", listOf("Kotlin", "Java", "C++")),
        ProjectTemplate(JAVA, "Java", "App simples em Java.", listOf("Java")),
        ProjectTemplate(KOTLIN, "Kotlin", "App simples em Kotlin.", listOf("Kotlin")),
    )

    /** Lido por qualquer agente que abra o projeto, também pelos que não têm um ficheiro global de instruções. */
    private fun agentGuide(name: String, packageName: String) = """
        # $name

        App Android `$packageName`, criada no AMATCH Studio Code: uma IDE que corre no próprio telemóvel Android.

        - O manifesto do projeto é `amatch.project.yaml`. Os ficheiros Gradle servem só para abrir o projeto num PC; não corras Gradle aqui.
        - Compilar: `amatch build`. Ver a correr: `amatch preview`. Instalar: `amatch install` abre o instalador do Android e o utilizador confirma.
        - Erros da app: `amatch logcat`. Navegador: `amatch browser`. Tudo o resto: `amatch help`; onde estás: `amatch info`.
        - Código em `src/`, recursos em `res/`.
    """.trimIndent() + "\n"

    /** Cria a pasta do projeto dentro de [projectsRoot] e devolve a pasta criada. */
    fun create(
        templateId: String,
        name: String,
        packageName: String,
        projectsRoot: File,
        minSdk: Int = AndroidSdkLevels.MIN_API,
        targetSdk: Int = AndroidSdkLevels.DEFAULT_TARGET_SDK,
        compileSdk: Int = AndroidSdkLevels.COMPILE_SDK,
    ): File {
        @Suppress("NAME_SHADOWING") val name = ProjectNames.cleanProjectName(name)
        require(ProjectNames.isValidProjectName(name)) {
            "Nome de projeto inválido. Usa letras, números, espaços ou - _ . + & !, até 50 caracteres."
        }
        require(ProjectNames.isValidPackage(packageName)) {
            "Pacote inválido. Exemplo: com.exemplo.meuapp (minúsculas, sem palavras reservadas do Java)."
        }
        require(all.any { it.id == templateId }) { "Modelo desconhecido: $templateId" }
        require(minSdk in supportedMinSdkLevels) {
            "minSdk não suportado pelo compilador atual. Escolha: ${supportedMinSdkLevels.joinToString()}."
        }
        require(compileSdk <= AndroidSdkLevels.COMPILE_SDK) {
            "compileSdk disponível neste ambiente: API ${AndroidSdkLevels.COMPILE_SDK}."
        }
        require(targetSdk in minSdk..compileSdk && targetSdk in supportedTargetSdkLevels) {
            "targetSdk deve estar entre minSdk e compileSdk (API ${minSdk} a ${compileSdk})."
        }
        val dir = File(projectsRoot, ProjectNames.folderName(name))
        require(!dir.exists()) { "Já existe um projeto chamado $name." }
        try {
            dir.mkdirs()
            dir.put("AGENTS.md", agentGuide(name, packageName))
            when (templateId) {
                CPP_NATIVE -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("cpp"), cpp = true, java = false, kotlin = false, entry = "native-activity", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/main.cpp", NATIVE_ACTIVITY_CPP)
                    dir.put("CMakeLists.txt", cmakeProject(dir.name, "src/native/main.cpp", nativeActivity = true))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                }
                JAVA_CPP -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("java", "cpp"), cpp = true, java = true, kotlin = false, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("CMakeLists.txt", cmakeProject(dir.name, "src/native/native-lib.cpp", nativeActivity = false))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                    dir.put("src/java/${packageName.replace('.', '/')}/MainActivity.java", javaActivity(packageName, native = true))
                }
                KOTLIN_CPP -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("kotlin", "cpp"), cpp = true, java = false, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("CMakeLists.txt", cmakeProject(dir.name, "src/native/native-lib.cpp", nativeActivity = false))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = true, useJavaHelper = false))
                }
                KOTLIN_JAVA_CPP -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("kotlin", "java", "cpp"), cpp = true, java = true, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("CMakeLists.txt", cmakeProject(dir.name, "src/native/native-lib.cpp", nativeActivity = false))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = true, useJavaHelper = true))
                    dir.put("src/java/${packageName.replace('.', '/')}/Greeter.java", greeterJava(packageName))
                }
                JAVA -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("java"), cpp = false, java = true, kotlin = false, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/java/${packageName.replace('.', '/')}/MainActivity.java", javaActivity(packageName, native = false))
                }
                COMPOSE -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("kotlin"), cpp = false, java = false, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", composeActivity(packageName))
                }
                KOTLIN -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("kotlin"), cpp = false, java = false, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = false, useJavaHelper = false))
                }
            }
            ensureDefaultLauncherIcons(dir)
            // Pure NativeActivity projects use the Clang/NDK + AAPT2 pipeline directly.
            // Do not generate Gradle/JVM scaffolding for a project with no Java/Kotlin sources.
            if (templateId != CPP_NATIVE) {
                GradleAndroidProject.write(
                    root = dir,
                    name = name,
                    packageName = packageName,
                    minSdk = minSdk,
                    targetSdk = targetSdk,
                    compileSdk = compileSdk,
                    hasKotlin = templateId == KOTLIN || templateId == COMPOSE || templateId == KOTLIN_CPP || templateId == KOTLIN_JAVA_CPP,
                    hasJava = templateId == JAVA || templateId == JAVA_CPP || templateId == KOTLIN_JAVA_CPP,
                    hasNative = templateId == JAVA_CPP || templateId == KOTLIN_CPP || templateId == KOTLIN_JAVA_CPP,
                    nativeActivity = false,
                    hasCompose = templateId == COMPOSE,
                )
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        return dir
    }

    /** Dá o ícone Android por omissão a um projeto que ainda não tem nenhum. */
    fun ensureDefaultLauncherIcons(projectDir: File) = DefaultLauncherIcon.ensure(projectDir)

    private fun File.put(relative: String, text: String) {
        val target = File(this, relative)
        target.parentFile?.mkdirs()
        target.writeText(text)
    }

    private fun nativeHeader(): String = """
        #pragma once

        // Header base do codigo nativo do AMATCH STUDIO CODE.
        // Coloca aqui as declaracoes partilhadas entre os ficheiros C/C++ do projeto.
    """.trimIndent() + "\n"

    private fun cmakeProject(name: String, source: String, nativeActivity: Boolean): String = buildString {
        appendLine("# Configuração CMake do módulo nativo Android.")
        appendLine("cmake_minimum_required(VERSION 3.22.1)")
        appendLine("project($name LANGUAGES C CXX)")
        appendLine()
        appendLine("set(CMAKE_C_STANDARD 17)")
        appendLine("set(CMAKE_C_STANDARD_REQUIRED ON)")
        appendLine("set(CMAKE_CXX_STANDARD 20)")
        appendLine("set(CMAKE_CXX_STANDARD_REQUIRED ON)")
        appendLine()
        appendLine("file(GLOB_RECURSE APP_NATIVE_SOURCES CONFIGURE_DEPENDS")
        appendLine("    src/native/*.c")
        appendLine("    src/native/*.cpp")
        appendLine("    src/native/*.cc")
        appendLine("    src/native/*.cxx")
        appendLine(")")
        appendLine()
        appendLine("add_library(app SHARED \${APP_NATIVE_SOURCES})")
        appendLine()
        appendLine("target_include_directories(app PRIVATE \${CMAKE_CURRENT_SOURCE_DIR}/src/native/include)")
        appendLine("find_library(ANDROID_LOG_LIBRARY log)")
        appendLine("target_link_libraries(app PRIVATE \${ANDROID_LOG_LIBRARY})")
        if (nativeActivity) {
            appendLine("find_library(ANDROID_LIBRARY android)")
            appendLine("target_link_libraries(app PRIVATE \${ANDROID_LIBRARY})")
        }
    }

    private fun yaml(
        name: String,
        packageName: String,
        languages: List<String>,
        cpp: Boolean,
        java: Boolean,
        kotlin: Boolean,
        entry: String,
        minSdk: Int,
        targetSdk: Int,
        compileSdk: Int,
    ): String =
        buildString {
            appendLine("name: ${ProjectNames.yamlName(name)}")
            appendLine("package: $packageName")
            appendLine("version: \"1.0.0\"")
            appendLine("languages:")
            languages.forEach { appendLine("  - $it") }
            appendLine("targets:")
            appendLine("  - id: app")
            appendLine("    type: android-app")
            appendLine("    minSdk: $minSdk")
            appendLine("    targetSdk: $targetSdk")
            appendLine("    compileSdk: $compileSdk")
            appendLine("    sources:")
            if (cpp) {
                appendLine("      cpp:")
                appendLine("        - src/native/*.cpp")
                appendLine("        - src/native/**/*.cpp")
            }
            if (java) {
                appendLine("      java:")
                appendLine("        - src/java/**/*.java")
            }
            if (kotlin) {
                appendLine("      kotlin:")
                appendLine("        - src/kotlin/**/*.kt")
            }
            appendLine("    entryPoint: $entry")
        }

    /** Nome C da funcao JNI: '_' no pacote vira '_1' e '.' vira '_'. */
    internal fun jniMangle(packageName: String): String = packageName.replace("_", "_1").replace('.', '_')

    private fun jniCpp(packageName: String): String = """
        #include <jni.h>
        #include <string>

        // Chamada por MainActivity.nativeGreeting() (Java/Kotlin -> C++ via JNI).
        extern "C" JNIEXPORT jstring JNICALL
        Java_${jniMangle(packageName)}_MainActivity_nativeGreeting(JNIEnv* env, jobject /* this */) {
            std::string text = "Olá do C++ compilado no próprio aparelho!";
            return env->NewStringUTF(text.c_str());
        }
    """.trimIndent() + "\n"

    private fun javaActivity(packageName: String, native: Boolean): String = buildString {
        val text = if (native) "nativeGreeting()" else "\"Olá do Java!\""
        appendLine("package $packageName;")
        appendLine()
        appendLine("import android.app.Activity;")
        appendLine("import android.os.Bundle;")
        appendLine("import android.view.Gravity;")
        appendLine("import android.widget.TextView;")
        appendLine()
        appendLine("public class MainActivity extends Activity {")
        if (native) {
            appendLine("    static {")
            appendLine("        System.loadLibrary(\"app\");")
            appendLine("    }")
            appendLine()
            appendLine("    private native String nativeGreeting();")
            appendLine()
        }
        appendLine("    @Override")
        appendLine("    protected void onCreate(Bundle savedInstanceState) {")
        appendLine("        super.onCreate(savedInstanceState);")
        appendLine("        TextView view = new TextView(this);")
        appendLine("        view.setText($text);")
        appendLine("        view.setTextSize(22f);")
        appendLine("        view.setGravity(Gravity.CENTER);")
        appendLine("        setContentView(view);")
        appendLine("    }")
        appendLine("}")
    }

    private fun kotlinActivity(packageName: String, native: Boolean, useJavaHelper: Boolean): String = buildString {
        val base = if (native) "nativeGreeting()" else "\"Olá do Kotlin!\""
        val text = if (useJavaHelper) "Greeter.decorate($base)" else base
        appendLine("package $packageName")
        appendLine()
        appendLine("import android.app.Activity")
        appendLine("import android.os.Bundle")
        appendLine("import android.view.Gravity")
        appendLine("import android.widget.TextView")
        appendLine()
        appendLine("class MainActivity : Activity() {")
        if (native) {
            appendLine("    external fun nativeGreeting(): String")
            appendLine()
            appendLine("    companion object {")
            appendLine("        init {")
            appendLine("            System.loadLibrary(\"app\")")
            appendLine("        }")
            appendLine("    }")
            appendLine()
        }
        appendLine("    override fun onCreate(savedInstanceState: Bundle?) {")
        appendLine("        super.onCreate(savedInstanceState)")
        appendLine("        val view = TextView(this)")
        appendLine("        view.text = $text")
        appendLine("        view.textSize = 22f")
        appendLine("        view.gravity = Gravity.CENTER")
        appendLine("        setContentView(view)")
        appendLine("    }")
        appendLine("}")
    }

    private fun composeActivity(packageName: String): String = """
        package $packageName

        import android.os.Bundle
        import androidx.activity.ComponentActivity
        import androidx.activity.compose.setContent
        import androidx.activity.enableEdgeToEdge
        import androidx.compose.foundation.isSystemInDarkTheme
        import androidx.compose.foundation.layout.Arrangement
        import androidx.compose.foundation.layout.Column
        import androidx.compose.foundation.layout.fillMaxSize
        import androidx.compose.foundation.layout.padding
        import androidx.compose.material3.Button
        import androidx.compose.material3.MaterialTheme
        import androidx.compose.material3.Scaffold
        import androidx.compose.material3.Text
        import androidx.compose.material3.darkColorScheme
        import androidx.compose.material3.lightColorScheme
        import androidx.compose.runtime.Composable
        import androidx.compose.runtime.getValue
        import androidx.compose.runtime.mutableIntStateOf
        import androidx.compose.runtime.saveable.rememberSaveable
        import androidx.compose.runtime.setValue
        import androidx.compose.ui.Alignment
        import androidx.compose.ui.Modifier
        import androidx.compose.ui.unit.dp

        class MainActivity : ComponentActivity() {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                enableEdgeToEdge()
                setContent {
                    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                        App()
                    }
                }
            }
        }

        @Composable
        fun App() {
            var count by rememberSaveable { mutableIntStateOf(0) }
            Scaffold(Modifier.fillMaxSize()) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Olá do Jetpack Compose!", style = MaterialTheme.typography.headlineSmall)
                    Button(onClick = { count++ }) { Text("Toques: ${'$'}count") }
                }
            }
        }
    """.trimIndent() + "\n"

    private fun greeterJava(packageName: String): String = """
        package $packageName;

        /** Classe Java usada pelo Kotlin: mostra a mistura das tres linguagens. */
        public final class Greeter {
            private Greeter() {}

            public static String decorate(String text) {
                return "[Java] " + text;
            }
        }
    """.trimIndent() + "\n"

    private val NATIVE_ACTIVITY_CPP = """
        #include <android/log.h>
        #include <android/native_activity.h>
        #include <android/native_window.h>
        #include <stdint.h>

        // Pinta a janela inteira de verde assim que ela e criada.
        static void onNativeWindowCreated(ANativeActivity*, ANativeWindow* window) {
            ANativeWindow_setBuffersGeometry(window, 0, 0, WINDOW_FORMAT_RGBA_8888);
            ANativeWindow_Buffer buffer;
            if (ANativeWindow_lock(window, &buffer, nullptr) != 0) return;
            uint32_t* pixels = static_cast<uint32_t*>(buffer.bits);
            for (int y = 0; y < buffer.height; ++y) {
                for (int x = 0; x < buffer.width; ++x) {
                    pixels[y * buffer.stride + x] = 0xFF50C84A;  // A B G R
                }
            }
            ANativeWindow_unlockAndPost(window);
        }

        // Ponto de entrada que o Android procura em toda NativeActivity.
        extern "C" void ANativeActivity_onCreate(ANativeActivity* activity, void*, size_t) {
            activity->callbacks->onNativeWindowCreated = onNativeWindowCreated;
            __android_log_print(ANDROID_LOG_INFO, "amatch", "Olá de um app C++ compilado no próprio aparelho!");
        }
    """.trimIndent() + "\n"
}
