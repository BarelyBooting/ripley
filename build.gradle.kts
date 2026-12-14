// Root build file. Versions live in gradle/libs.versions.toml.
// AGP 9 provides Kotlin itself, so there is no org.jetbrains.kotlin.android plugin here.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
