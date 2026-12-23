buildscript {
    dependencies {
        // AGP compiles Kotlin itself, but with an older compiler unless a newer one is on the classpath.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
