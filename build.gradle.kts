plugins {
    id("com.android.application") version "8.13.2" apply false
    // Alinhado com o compilador on-device usado pelo KotlinInstaller.
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
}
