package com.amatchstudio.code.buildengine

/** Arquitetura deste aparelho: decide que pacotes descarregar e para que ABI se compila. */
enum class DeviceAbi(
    /** Nome da ABI no Android, a pasta dentro de `lib/` no APK. */
    val abi: String,
    val termuxArch: String,
    val ubuntuArch: String,
    val triple: String,
) {
    ARM64("arm64-v8a", "aarch64", "arm64", "aarch64-linux-android"),
    X86_64("x86_64", "x86_64", "amd64", "x86_64-linux-android");

    companion object {
        /** O Android diz `x86_64`; numa JVM de secretária seria `amd64`, onde se mantém o alvo ARM64. */
        fun fromOsArch(osArch: String?): DeviceAbi = if (osArch == "x86_64") X86_64 else ARM64

        val current: DeviceAbi by lazy { fromOsArch(System.getProperty("os.arch")) }
    }
}
