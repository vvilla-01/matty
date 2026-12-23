// Same toolchain as MarkOut: AGP 9.5.3 compiles Kotlin itself, so there is no
// org.jetbrains.kotlin.android plugin; Kotlin compiler plugins are applied directly. It brings
// Kotlin 2.2.10 for that; naming a newer one here is how it is told to use that instead.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
}
