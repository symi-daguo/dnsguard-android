// DNSGuard uses AGP 9 built-in Kotlin: the org.jetbrains.kotlin.android plugin
// is intentionally NOT applied. KGP is pinned here only to raise the built-in
// version to the latest stable Kotlin.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
