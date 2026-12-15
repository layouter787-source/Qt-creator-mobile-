package com.amatchstudio.code.projectmodel

/**
 * Formato leve de projeto do AMATCH STUDIO CODE.
 *
 * Nao executa scripts Gradle. Descreve explicitamente modulos e dependencias para que
 * o motor QBuild possa construir um grafo verificavel sem iniciar uma JVM de build pesada.
 */
enum class BuildModuleType(val yamlValue: String) {
    ANDROID_APP("android-app"),
    ANDROID_LIBRARY("android-library"),
    JAVA_LIBRARY("java-library"),
    NATIVE_LIBRARY("native-library");

    val isAndroid: Boolean
        get() = this == ANDROID_APP || this == ANDROID_LIBRARY

    companion object {
        fun fromYaml(value: String): BuildModuleType =
            entries.firstOrNull { it.yamlValue == value.trim().lowercase() }
                ?: throw ProjectModelException("Tipo de modulo desconhecido: '$value'.")
    }
}

enum class BuildDependencyKind { PROJECT, MAVEN, FILE }

enum class BuildDependencyScope(val yamlValue: String) {
    API("api"),
    IMPLEMENTATION("implementation"),
    COMPILE_ONLY("compileOnly"),
    RUNTIME_ONLY("runtimeOnly");

    companion object {
        fun fromYaml(value: String): BuildDependencyScope =
            entries.firstOrNull { it.yamlValue.equals(value.trim(), ignoreCase = true) }
                ?: throw ProjectModelException("Scope de dependencia desconhecido: '$value'.")
    }
}

data class BuildDependency(
    val kind: BuildDependencyKind,
    val notation: String,
    val scope: BuildDependencyScope = BuildDependencyScope.IMPLEMENTATION,
)

data class BuildModule(
    val id: String,
    /** Pasta do modulo relativa a raiz do workspace, com separadores '/'. */
    val path: String,
    val type: BuildModuleType,
    val namespace: String? = null,
    val minSdk: Int? = null,
    val dependencies: List<BuildDependency> = emptyList(),
)

data class BuildWorkspace(
    val schemaVersion: Int,
    val name: String,
    val modules: List<BuildModule>,
) {
    fun validate() {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw ProjectModelException(
                "Versao de amatch.build.yaml nao suportada: $schemaVersion. " +
                    "Versao suportada: $CURRENT_SCHEMA_VERSION."
            )
        }
        if (name.isBlank()) throw ProjectModelException("O workspace precisa de um nome.")
        if (modules.isEmpty()) throw ProjectModelException("O workspace nao declara modulos.")

        val duplicateIds = modules.groupBy { it.id }.filterValues { it.size > 1 }.keys
        if (duplicateIds.isNotEmpty()) {
            throw ProjectModelException("IDs de modulo duplicados: ${duplicateIds.sorted().joinToString()}.")
        }
        val duplicatePaths = modules.groupBy { it.path }.filterValues { it.size > 1 }.keys
        if (duplicatePaths.isNotEmpty()) {
            throw ProjectModelException("Pastas de modulo repetidas: ${duplicatePaths.sorted().joinToString()}.")
        }

        val ids = modules.map { it.id }.toSet()
        modules.forEach { module ->
            if (!MODULE_ID.matches(module.id)) {
                throw ProjectModelException("ID de modulo invalido: '${module.id}'.")
            }
            if (!isSafeRelativePath(module.path, allowWorkspaceRoot = true)) {
                throw ProjectModelException("Caminho de modulo invalido ou fora do workspace: '${module.path}'.")
            }
            if (module.namespace != null && !JAVA_PACKAGE.matches(module.namespace)) {
                throw ProjectModelException("Namespace invalido no modulo '${module.id}': '${module.namespace}'.")
            }
            if (module.type.isAndroid) {
                if (module.namespace.isNullOrBlank()) {
                    throw ProjectModelException("Modulo Android '${module.id}' precisa declarar namespace.")
                }
                if (module.minSdk != null && module.minSdk !in 1..100) {
                    throw ProjectModelException("minSdk invalido no modulo '${module.id}': ${module.minSdk}.")
                }
            } else if (module.minSdk != null) {
                throw ProjectModelException("minSdk so pode ser declarado em modulos Android ('${module.id}').")
            }

            module.dependencies.forEach { dependency ->
                when (dependency.kind) {
                    BuildDependencyKind.PROJECT -> {
                        if (!MODULE_ID.matches(dependency.notation) || dependency.notation !in ids) {
                            throw ProjectModelException(
                                "O modulo '${module.id}' depende de um modulo inexistente: '${dependency.notation}'."
                            )
                        }
                        if (dependency.notation == module.id) {
                            throw ProjectModelException("O modulo '${module.id}' nao pode depender de si proprio.")
                        }
                    }
                    BuildDependencyKind.MAVEN -> validateMavenNotation(module.id, dependency.notation)
                    BuildDependencyKind.FILE -> if (!isSafeRelativePath(dependency.notation)) {
                        throw ProjectModelException(
                            "Dependencia local invalida no modulo '${module.id}': '${dependency.notation}'."
                        )
                    }
                }
            }
        }

        if (modules.none { it.type == BuildModuleType.ANDROID_APP }) {
            throw ProjectModelException("O workspace precisa de pelo menos um modulo android-app.")
        }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        private val MODULE_ID = Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$")
        private val JAVA_PACKAGE = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*$")
        private val MAVEN_GROUP = Regex("^[A-Za-z0-9_.-]+$")
        private val MAVEN_ARTIFACT = Regex("^[A-Za-z0-9_.-]+$")
        private val MAVEN_VERSION = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

        private fun isSafeRelativePath(value: String, allowWorkspaceRoot: Boolean = false): Boolean {
            if (allowWorkspaceRoot && value == ".") return true
            if (value.isBlank() || value.contains(92.toChar()) || value.startsWith('/') ||
                Regex("^[A-Za-z]:").containsMatchIn(value)
            ) return false
            val parts = value.split('/')
            return parts.all { it.isNotBlank() && it != "." && it != ".." }
        }

        private fun validateMavenNotation(moduleId: String, notation: String) {
            val parts = notation.split(':')
            if (parts.size != 3 || !MAVEN_GROUP.matches(parts[0]) ||
                !MAVEN_ARTIFACT.matches(parts[1]) || !MAVEN_VERSION.matches(parts[2])
            ) {
                throw ProjectModelException(
                    "Dependencia Maven invalida no modulo '$moduleId': '$notation'. " +
                        "Use group:artifact:version com versao fixa."
                )
            }
        }
    }
}
