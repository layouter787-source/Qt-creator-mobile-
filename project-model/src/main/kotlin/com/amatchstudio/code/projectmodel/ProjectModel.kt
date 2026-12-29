package com.amatchstudio.code.projectmodel

/** Linguagens suportadas em um projeto do usuario. */
enum class Language {
    C, CPP, JAVA, KOTLIN;

    companion object {
        fun fromYamlValue(value: String): Language = when (value.lowercase()) {
            "c" -> C
            "cpp", "c++" -> CPP
            "java" -> JAVA
            "kotlin" -> KOTLIN
            else -> throw ProjectModelException("Linguagem desconhecida: '$value'")
        }
    }
}

/** Como o APK final expoe o codigo nativo ao Android. */
enum class EntryPoint {
    NATIVE_ACTIVITY,
    KOTLIN_WRAPPER;

    companion object {
        fun fromYamlValue(value: String): EntryPoint = when (value.lowercase()) {
            "native-activity" -> NATIVE_ACTIVITY
            "kotlin-wrapper" -> KOTLIN_WRAPPER
            else -> throw ProjectModelException("entryPoint desconhecido: '$value'")
        }
    }
}

data class NativeDependency(
    val name: String,
    val type: String,
    val path: String,
)

data class TargetSources(
    val c: List<String> = emptyList(),
    val cpp: List<String> = emptyList(),
    val kotlin: List<String> = emptyList(),
    val java: List<String> = emptyList(),
) {
    /**
     * Junta as linguagens que o projeto não declara mas pode ter nas pastas do costume. Sem isto, um `.c` ou um
     * `.java` acrescentado depois ficava de fora sem aviso. O que está declarado fica como está.
     */
    fun withUsualFolders(entryPoint: EntryPoint): TargetSources {
        fun under(folder: String, vararg extensions: String) = extensions.flatMap { listOf("$folder/*.$it", "$folder/**/*.$it") }
        // Uma app só nativa não tem Java nem Kotlin.
        val jvm = entryPoint != EntryPoint.NATIVE_ACTIVITY
        return TargetSources(
            c = c.ifEmpty { under("src/native", "c") },
            cpp = if (cpp.isEmpty() || "src/native/*.cpp" in cpp) (cpp + under("src/native", "cpp", "cc", "cxx")).distinct() else cpp,
            kotlin = if (kotlin.isEmpty() && jvm) under("src/kotlin", "kt") + under("src/java", "kt") else kotlin,
            java = if (java.isEmpty() && jvm) under("src/java", "java") + under("src/kotlin", "java") else java,
        )
    }
}

/** API levels available to the current on-device Android packaging toolchain. */
object AndroidSdkLevels {
    const val MIN_API = 26
    const val COMPILE_SDK = 37
    const val DEFAULT_TARGET_SDK = 37
}

data class Target(
    val id: String,
    val type: String,
    val minSdk: Int,
    val sources: TargetSources,
    val nativeDeps: List<NativeDependency> = emptyList(),
    val entryPoint: EntryPoint,
    /** API the generated app is tested against. Defaults to minSdk for older project files. */
    val targetSdk: Int = minSdk,
    /** Compile platform represented by the bundled android.jar; currently fixed by this build engine. */
    val compileSdk: Int = AndroidSdkLevels.COMPILE_SDK,
)

data class ProjectModel(
    val name: String,
    val packageName: String,
    val version: String,
    val languages: List<Language>,
    val targets: List<Target>,
    /** Número que tem de subir em cada versão publicada; [version] é o nome que as pessoas veem. */
    val versionCode: Int = 1,
) {
    /**
     * Valida consistencia entre `entryPoint` e as fontes declaradas.
     * Um target NATIVE_ACTIVITY nao pode conter fontes Kotlin/Java, pois o
     * APK final e puramente nativo (sem ART carregando bytecode gerado pelo usuario).
     */
    fun validate() {
        for (target in targets) {
            if (target.minSdk !in AndroidSdkLevels.MIN_API..AndroidSdkLevels.COMPILE_SDK) {
                throw ProjectModelException(
                    "Target '${target.id}': minSdk deve estar entre API ${AndroidSdkLevels.MIN_API} e ${AndroidSdkLevels.COMPILE_SDK}."
                )
            }
            if (target.compileSdk > AndroidSdkLevels.COMPILE_SDK) {
                throw ProjectModelException(
                    "Target '${target.id}': este pipeline usa compileSdk ${AndroidSdkLevels.COMPILE_SDK}; outro nível ainda não está instalado."
                )
            }
            if (target.targetSdk !in target.minSdk..target.compileSdk) {
                throw ProjectModelException(
                    "Target '${target.id}': targetSdk deve estar entre minSdk e compileSdk."
                )
            }
            if (target.entryPoint == EntryPoint.NATIVE_ACTIVITY) {
                if (target.sources.kotlin.isNotEmpty() || target.sources.java.isNotEmpty()) {
                    throw ProjectModelException(
                        "Target '${target.id}' usa entryPoint 'native-activity' mas declara fontes " +
                            "Kotlin/Java. Use 'kotlin-wrapper' para projetos mistos."
                    )
                }
            }
            if (target.sources.c.isEmpty() && target.sources.cpp.isEmpty() && target.sources.kotlin.isEmpty() && target.sources.java.isEmpty()) {
                throw ProjectModelException("Target '${target.id}' não declara nenhum arquivo fonte.")
            }
        }
    }
}

class ProjectModelException(message: String) : Exception(message)
