package com.amatchstudio.code.buildengine

data class Aapt2Config(
    val aapt2Path: String,
    /** Caminho para o android.jar (framework) contra o qual os recursos sao resolvidos. */
    val androidJarPath: String,
    /** Usados quando o manifesto não traz a sua própria versão. */
    val versionCode: Int = 1,
    val versionName: String = "1.0",
)

/** d8 e uma ferramenta Java: `java -cp d8.jar com.android.tools.r8.D8 ...`. */
data class D8Config(
    val javaPath: String,
    val d8JarPath: String,
    /** Android framework classes used for resolution; required for Activity and platform types. */
    val androidJarPath: String? = null,
    /** Target API used by D8 when selecting bytecode and library desugaring behaviour. */
    val minApi: Int? = null,
)

/**
 * Configuracao de assinatura. A assinatura roda EM PROCESSO (apksig); [javaPath] e
 * [apksignerJarPath] ficam por compatibilidade com quem ja constroi esta classe e nao sao usados
 * pelo [ApkSignerExecutor] (ver [ApkSignerCommandBuilder] para o caminho antigo via CLI).
 */
data class ApkSignerConfig(
    val javaPath: String,
    val apksignerJarPath: String,
    val keystorePath: String,
    val keystorePassword: String,
    val keyAlias: String,
    val keyPassword: String,
    /** Tipo explicito PKCS12/JKS; null tenta PKCS12 e depois JKS. */
    val keystoreType: String? = null,
    /**
     * minSdk do APK, usado por apksig para escolher os esquemas de assinatura: abaixo de 24 inclui
     * v1 (JAR) alem de v2/v3. O padrao 21 e conservador (assina com v1+v2+v3).
     */
    val minSdkVersion: Int = 21,
)

/** keytool E um binario nativo, incluso no JDK (bin/keytool). Mantido por compatibilidade; nao e mais usado. */
data class KeytoolConfig(
    val keytoolPath: String,
)
