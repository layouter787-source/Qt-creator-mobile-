package com.amatchstudio.code.buildengine

import com.amatchstudio.code.projectmodel.Language
import java.io.File

/** Caminhos centralizados dos toolchains e ferramentas de empacotamento. */
class ToolchainPaths(val toolchainRoot: File) {
    val cppDir = File(toolchainRoot, ToolchainLayout.subdirFor(Language.CPP))
    val javaDir = File(toolchainRoot, ToolchainLayout.subdirFor(Language.JAVA))
    val kotlinDir = File(toolchainRoot, ToolchainLayout.subdirFor(Language.KOTLIN))
    val packagingDir = File(toolchainRoot, PackagingLayout.SUBDIR)

    val clang = File(cppDir, ToolchainLayout.mainBinaryNameFor(Language.CPP))
    val sysroot = File(cppDir, "sysroot")

    val java = File(javaDir, PackagingLayout.JAVA_BINARY)
    val javac = File(javaDir, PackagingLayout.JAVAC_BINARY)
    val keytool = File(javaDir, PackagingLayout.KEYTOOL_BINARY)
    val jvmLibrary = File(javaDir, PackagingLayout.JVM_LIBRARY)

    val kotlinCompilerJar = File(kotlinDir, "lib/kotlin-compiler.jar")
    val kotlinPreloaderJar = File(kotlinDir, "lib/kotlin-preloader.jar")
    val libraryRepository = File(kotlinDir, BundledKotlin.REPOSITORY)

    val aapt2 = File(packagingDir, PackagingLayout.AAPT2_BINARY)
    val d8Jar = File(packagingDir, PackagingLayout.D8_JAR)
    val apksignerJar = File(packagingDir, PackagingLayout.APKSIGNER_JAR)
    val androidJar = File(packagingDir, PackagingLayout.ANDROID_JAR)
    val debugKeystore = File(packagingDir, PackagingLayout.DEBUG_KEYSTORE)
}
