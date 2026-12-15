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
    private val PROJECT_NAME = Regex("[A-Za-z][A-Za-z0-9_-]{0,39}")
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

    /** Níveis oferecidos pelo formulário e aceitos pelo compilador atual do AMATCH STUDIO CODE. */
    val supportedMinSdkLevels = (AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK).toList()
    val supportedTargetSdkLevels = (AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK).toList()

    val all: List<ProjectTemplate> = listOf(
        ProjectTemplate(CPP_NATIVE, "C/C++ Native + CMake", "Aplicativo Android nativo em C++ com CMakeLists.txt e NDK.", listOf("C++")),
        ProjectTemplate(JAVA_CPP, "Java + C/C++ + CMake", "Activity Java chamando uma biblioteca C++ via JNI e CMake.", listOf("Java", "C++")),
        ProjectTemplate(KOTLIN_CPP, "Kotlin + C/C++ + CMake", "Activity Kotlin chamando uma biblioteca C++ via JNI e CMake.", listOf("Kotlin", "C++")),
        ProjectTemplate(KOTLIN_JAVA_CPP, "Kotlin + Java + C/C++ + CMake", "Projeto misto com Kotlin, Java, JNI e CMake.", listOf("Kotlin", "Java", "C++")),
        ProjectTemplate(JAVA, "Java", "App simples em Java.", listOf("Java")),
        ProjectTemplate(KOTLIN, "Kotlin", "App simples em Kotlin.", listOf("Kotlin")),
    )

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
        require(ProjectNames.isValidProjectName(name)) {
            "Nome de projeto invalido. Use letras, numeros, '-' ou '_' e comece com uma letra."
        }
        require(ProjectNames.isValidPackage(packageName)) {
            "Pacote invalido. Exemplo: com.exemplo.meuapp (minusculas, sem palavras reservadas do Java)."
        }
        require(all.any { it.id == templateId }) { "Modelo desconhecido: $templateId" }
        require(minSdk in supportedMinSdkLevels) {
            "minSdk não suportado pelo compilador atual. Escolha: ${supportedMinSdkLevels.joinToString()}."
        }
        require(compileSdk == AndroidSdkLevels.COMPILE_SDK) {
            "compileSdk disponível neste ambiente: API ${AndroidSdkLevels.COMPILE_SDK}."
        }
        require(targetSdk in minSdk..compileSdk && targetSdk in supportedTargetSdkLevels) {
            "targetSdk deve estar entre minSdk e compileSdk (API ${minSdk} a ${compileSdk})."
        }
        val dir = File(projectsRoot, name)
        require(!dir.exists()) { "Ja existe um projeto chamado $name." }
        try {
            dir.mkdirs()
            when (templateId) {
                CPP_NATIVE -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("cpp"), cpp = true, java = false, kotlin = false, entry = "native-activity", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/main.cpp", NATIVE_ACTIVITY_CPP)
                    dir.put("CMakeLists.txt", cmakeProject(name, "src/native/main.cpp", nativeActivity = true))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                }
                JAVA_CPP -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("java", "cpp"), cpp = true, java = true, kotlin = false, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("CMakeLists.txt", cmakeProject(name, "src/native/native-lib.cpp", nativeActivity = false))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                    dir.put("src/java/${packageName.replace('.', '/')}/MainActivity.java", javaActivity(packageName, native = true))
                }
                KOTLIN_CPP -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("kotlin", "cpp"), cpp = true, java = false, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("CMakeLists.txt", cmakeProject(name, "src/native/native-lib.cpp", nativeActivity = false))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = true, useJavaHelper = false))
                }
                KOTLIN_JAVA_CPP -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("kotlin", "java", "cpp"), cpp = true, java = true, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("CMakeLists.txt", cmakeProject(name, "src/native/native-lib.cpp", nativeActivity = false))
                    dir.put("src/native/include/amatch_native.h", nativeHeader())
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = true, useJavaHelper = true))
                    dir.put("src/java/${packageName.replace('.', '/')}/Greeter.java", greeterJava(packageName))
                }
                JAVA -> {
                    dir.put("amatch.project.yaml", yaml(name, packageName, listOf("java"), cpp = false, java = true, kotlin = false, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/java/${packageName.replace('.', '/')}/MainActivity.java", javaActivity(packageName, native = false))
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
                    hasKotlin = templateId == KOTLIN || templateId == KOTLIN_CPP || templateId == KOTLIN_JAVA_CPP,
                    hasJava = templateId == JAVA || templateId == JAVA_CPP || templateId == KOTLIN_JAVA_CPP,
                    hasNative = templateId == JAVA_CPP || templateId == KOTLIN_CPP || templateId == KOTLIN_JAVA_CPP,
                    nativeActivity = false,
                )
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        return dir
    }

    /**
     * Supplies a default launcher icon only when the project has no user artwork.
     *
     * Older projects may contain just one density or an adaptive/vector launcher resource.
     * Filling the other density buckets with our default artwork would make the project list
     * display that fallback instead of the user's icon. If custom artwork is present, remove
     * only PNGs that exactly match our generated fallback and preserve every user resource.
     */
    fun ensureDefaultLauncherIcons(projectDir: File) {
        val buckets = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
        val defaultBytes = buckets.associateWith { bucket ->
            val resource = "/project-icons/ic_launcher_${bucket}.png"
            ProjectTemplates::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
                ?: error("Recurso padrão do ícone ausente: $resource")
        }

        val resourceRoot = File(projectDir, "res")
        val hasCustomLauncher = resourceRoot.takeIf { it.isDirectory }
            ?.walkTopDown()
            ?.filter { it.isFile && it.nameWithoutExtension == "ic_launcher" }
            ?.any { file ->
                val bucket = file.parentFile?.name?.removePrefix("mipmap-")
                val generated = if (file.name == "ic_launcher.png") bucket?.let { defaultBytes[it] } else null
                generated == null || !runCatching { file.readBytes().contentEquals(generated) }.getOrDefault(false)
            } == true

        if (hasCustomLauncher) {
            for (bucket in buckets) {
                val target = File(resourceRoot, "mipmap-$bucket/ic_launcher.png")
                val generated = defaultBytes.getValue(bucket)
                if (target.isFile && runCatching { target.readBytes().contentEquals(generated) }.getOrDefault(false)) {
                    target.delete()
                }
            }
            return
        }

        for (bucket in buckets) {
            val target = File(resourceRoot, "mipmap-$bucket/ic_launcher.png")
            if (!target.isFile) {
                target.parentFile?.mkdirs()
                target.writeBytes(defaultBytes.getValue(bucket))
            }
        }
    }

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
            appendLine("name: $name")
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
            std::string text = "Ola do C++ compilado no proprio aparelho!";
            return env->NewStringUTF(text.c_str());
        }
    """.trimIndent() + "\n"

    private fun javaActivity(packageName: String, native: Boolean): String = buildString {
        val text = if (native) "nativeGreeting()" else "\"Ola do Java!\""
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
        val base = if (native) "nativeGreeting()" else "\"Ola do Kotlin!\""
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
            __android_log_print(ANDROID_LOG_INFO, "amatch", "Ola de um app C++ compilado no proprio aparelho!");
        }
    """.trimIndent() + "\n"
}
