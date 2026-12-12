package com.qtcreatormobile.buildengine

data class Aapt2Config(
    val aapt2Path: String,
    /** Caminho para o android.jar (framework) contra o qual os recursos sao resolvidos. */
    val androidJarPath: String,
    /** Optional Android res/ source directory to compile before linking. */
    val resourcesDir: String? = null,
    /** SDK levels injected into the final manifest during resource linking. */
    val minSdkVersion: Int = 26,
    val targetSdkVersion: Int = 36,
)

/** d8 e uma ferramenta Java: `java -cp d8.jar com.android.tools.r8.D8 ...`. */
data class D8Config(
    val javaPath: String,
    val d8JarPath: String,
    /** Android framework jar passed to D8 with --lib. */
    val androidJarPath: String,
    /** Minimum Android API level passed to D8 with --min-api. */
    val minApi: Int,
)

/** apksigner tambem e uma ferramenta Java: `java -jar apksigner.jar sign ...`. */
data class ApkSignerConfig(
    val javaPath: String,
    val apksignerJarPath: String,
    val keystorePath: String,
    val keystorePassword: String,
    val keyAlias: String,
    val keyPassword: String,
    /** Optional explicit PKCS12/JKS type; null tries PKCS12 then JKS. */
    val keystoreType: String? = null,
    /** Minimum Android API supported by the APK, used to choose compatible signature schemes. */
    val minSdkVersion: Int = 26,
)

