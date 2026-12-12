package com.qtcreatormobile.projectmodel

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

    /** Sugere um pacote a partir do nome do projeto (ex.: "Meu-App" -> "com.qtcm.meuapp"). */
    fun suggestPackage(projectName: String): String {
        val tail = projectName.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { "app" }
        val segment = if (tail.first().isDigit()) "app$tail" else tail
        val candidate = "com.qtcm.$segment"
        return if (isValidPackage(candidate)) candidate else "com.qtcm.app"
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
    const val JAVA_KOTLIN = "java-kotlin"

    val all: List<ProjectTemplate> = listOf(
        ProjectTemplate(CPP_NATIVE, "C++ (NativeActivity)", "App 100% nativo, sem Java nem Kotlin.", listOf("C++")),
        ProjectTemplate(JAVA_CPP, "Java + C++", "Activity em Java chamando C++ por JNI.", listOf("Java", "C++")),
        ProjectTemplate(KOTLIN_CPP, "Kotlin + C++", "Activity em Kotlin chamando C++ por JNI.", listOf("Kotlin", "C++")),
        ProjectTemplate(KOTLIN_JAVA_CPP, "Kotlin + Java + C++", "Kotlin, uma classe Java e C++ por JNI.", listOf("Kotlin", "Java", "C++")),
        ProjectTemplate(JAVA, "Java", "App simples em Java.", listOf("Java")),
        ProjectTemplate(KOTLIN, "Kotlin", "App simples em Kotlin.", listOf("Kotlin")),
        ProjectTemplate(JAVA_KOTLIN, "Java + Kotlin", "Kotlin chama uma classe Java sem C/C++.", listOf("Java", "Kotlin")),
    )

    /** Cria a pasta do projeto dentro de [projectsRoot] e devolve a pasta criada. */
    fun create(
        templateId: String,
        name: String,
        packageName: String,
        projectsRoot: File,
        minSdk: Int = AndroidSdkSupport.MIN_API,
        targetSdk: Int = AndroidSdkSupport.MAX_STABLE_API,
        compileSdk: Int = AndroidSdkSupport.DEFAULT_COMPILE_API,
    ): File {
        require(ProjectNames.isValidProjectName(name)) {
            "Nome de projeto invalido. Use letras, numeros, '-' ou '_' e comece com uma letra."
        }
        require(ProjectNames.isValidPackage(packageName)) {
            "Pacote invalido. Exemplo: com.exemplo.meuapp (minusculas, sem palavras reservadas do Java)."
        }
        require(all.any { it.id == templateId }) { "Modelo desconhecido: $templateId" }
        require(minSdk in AndroidSdkSupport.MIN_API..AndroidSdkSupport.MAX_STABLE_API) {
            "SDK mínimo não suportado. Escolha entre API 26 e API 36."
        }
        require(compileSdk in AndroidSdkSupport.MIN_COMPILE_API..AndroidSdkSupport.MAX_STABLE_API) {
            "Compile SDK nao suportado. Escolha API 34, 35 ou 36."
        }
        require(targetSdk in minSdk..compileSdk) {
            "SDK de destino deve estar entre minSdk e compileSdk."
        }
        val dir = File(projectsRoot, name)
        require(!dir.exists()) { "Ja existe um projeto chamado $name." }
        try {
            dir.mkdirs()
            ensureLauncherResources(dir)
            when (templateId) {
                CPP_NATIVE -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("cpp"), cpp = true, java = false, kotlin = false, entry = "native-activity", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/main.cpp", NATIVE_ACTIVITY_CPP)
                }
                JAVA_CPP -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("java", "cpp"), cpp = true, java = true, kotlin = false, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("src/java/${packageName.replace('.', '/')}/MainActivity.java", javaActivity(packageName, native = true))
                }
                KOTLIN_CPP -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("kotlin", "cpp"), cpp = true, java = false, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = true, useJavaHelper = false))
                }
                KOTLIN_JAVA_CPP -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("kotlin", "java", "cpp"), cpp = true, java = true, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/native/native-lib.cpp", jniCpp(packageName))
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = true, useJavaHelper = true))
                    dir.put("src/java/${packageName.replace('.', '/')}/Greeter.java", greeterJava(packageName))
                }
                JAVA -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("java"), cpp = false, java = true, kotlin = false, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/java/${packageName.replace('.', '/')}/MainActivity.java", javaActivity(packageName, native = false))
                }
                KOTLIN -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("kotlin"), cpp = false, java = false, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = false, useJavaHelper = false))
                }
                JAVA_KOTLIN -> {
                    dir.put("qtcm.project.yaml", yaml(name, packageName, listOf("java", "kotlin"), cpp = false, java = true, kotlin = true, entry = "kotlin-wrapper", minSdk = minSdk, targetSdk = targetSdk, compileSdk = compileSdk))
                    dir.put("src/java/${packageName.replace('.', '/')}/Greeter.java", greeterJava(packageName))
                    dir.put("src/kotlin/${packageName.replace('.', '/')}/MainActivity.kt", kotlinActivity(packageName, native = false, useJavaHelper = true))
                }
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        return dir
    }

    /**
     * Supplies a default adaptive Android launcher icon for new and older projects.
     * A user-provided mipmap/ic_launcher resource takes precedence over the generated art.
     */
    fun ensureLauncherResources(projectDir: File) {
        val res = File(projectDir, "res")
        val generatedIcon = File(res, "mipmap-anydpi-v26/ic_launcher.xml")
        val customIconExists = res.walkTopDown().any { file ->
            file.isFile &&
                file.nameWithoutExtension == "ic_launcher" &&
                file.absoluteFile != generatedIcon.absoluteFile
        }
        if (customIconExists) {
            if (generatedIcon.isFile && generatedIcon.readText().contains("qtcm-default-launcher")) {
                generatedIcon.delete()
            }
            return
        }
        if (generatedIcon.isFile) return

        projectDir.put("res/values/qtcm_launcher_colors.xml", LAUNCHER_COLORS)
        projectDir.put("res/drawable/qtcm_launcher_foreground.xml", LAUNCHER_FOREGROUND)
        projectDir.put("res/mipmap-anydpi-v26/ic_launcher.xml", ADAPTIVE_LAUNCHER)
    }

    private const val LAUNCHER_COLORS = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="qtcm_launcher_background">#142C20</color>
</resources>
"""

    private const val LAUNCHER_FOREGROUND = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp"
    android:viewportWidth="108" android:viewportHeight="108">
    <path android:strokeColor="#A4C639" android:strokeWidth="5"
        android:strokeLineCap="round" android:pathData="M38,32 L30,20 M70,32 L78,20" />
    <path android:fillColor="#A4C639"
        android:pathData="M24,48 C24,34 35,24 49,24 L59,24 C73,24 84,35 84,49 L84,64 L24,64 Z" />
    <path android:fillColor="#FFFFFF"
        android:pathData="M39,43 a3.5,3.5 0,1 0,0.1 0 M69,43 a3.5,3.5 0,1 0,0.1 0" />
    <path android:fillColor="#A4C639"
        android:pathData="M22,68 C22,65 25,62 28,62 L80,62 C83,62 86,65 86,68 L86,82 C86,85 83,88 80,88 L28,88 C25,88 22,85 22,82 Z" />
    <path android:fillColor="#A4C639"
        android:pathData="M12,68 C12,65 15,63 18,63 L21,63 L21,82 L18,82 C15,82 12,80 12,77 Z M87,63 L90,63 C93,63 96,65 96,68 L96,77 C96,80 93,82 90,82 L87,82 Z" />
    <path android:fillColor="#A4C639"
        android:pathData="M35,86 L47,86 L47,98 C47,101 44,103 41,103 C38,103 35,101 35,98 Z M61,86 L73,86 L73,98 C73,101 70,103 67,103 C64,103 61,101 61,98 Z" />
</vector>
"""

    private const val ADAPTIVE_LAUNCHER = """<?xml version="1.0" encoding="utf-8"?>
<!-- qtcm-default-launcher: replace this resource or add mipmap/ic_launcher.png to use custom art. -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/qtcm_launcher_background" />
    <foreground android:drawable="@drawable/qtcm_launcher_foreground" />
</adaptive-icon>
"""

    private fun File.put(relative: String, text: String) {
        val target = File(this, relative)
        target.parentFile?.mkdirs()
        target.writeText(text)
    }

    private fun yaml(name: String, packageName: String, languages: List<String>, cpp: Boolean, java: Boolean, kotlin: Boolean, entry: String, minSdk: Int, targetSdk: Int, compileSdk: Int): String =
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
            __android_log_print(ANDROID_LOG_INFO, "QtCm", "Ola de um app C++ compilado no proprio aparelho!");
        }
    """.trimIndent() + "\n"
}
