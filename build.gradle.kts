// AGP 9 compiles Kotlin itself (built-in Kotlin), so there is no kotlin-android plugin.
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
