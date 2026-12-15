package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language

/** Layout dos toolchains privados dentro de <filesDir>/toolchain/. */
object ToolchainLayout {
    fun subdirFor(language: Language): String = when (language) {
        Language.C, Language.CPP -> "cpp"
        Language.JAVA -> "java"
        Language.KOTLIN -> "kotlin"
    }

    /**
     * Artefacto principal que valida a instalacao. O JDK e validado pelo
     * runtime java; Kotlin e validado pelo JAR real do compilador, nao pelo
     * script Bash bin/kotlinc que pode nao ter interpretador no Android.
     */
    fun mainBinaryNameFor(language: Language): String = when (language) {
        Language.C, Language.CPP -> "usr/bin/clang"
        Language.JAVA -> PackagingLayout.JAVA_BINARY
        Language.KOTLIN -> "lib/kotlin-compiler.jar"
    }
}
