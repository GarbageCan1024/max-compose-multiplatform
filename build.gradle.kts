buildscript {
    val sdkGroup = providers.gradleProperty("GROUP").get()
    val sdkVersion = providers.gradleProperty("VERSION_NAME").get()
    dependencies { classpath("$sdkGroup:max-cmp-gradle-plugin:$sdkVersion") }
}

plugins {
    alias(libs.plugins.android.app) apply false
    alias(libs.plugins.android.kmp) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.maven.publish) apply false
}

allprojects {
    group = providers.gradleProperty("GROUP").get()
    version = providers.gradleProperty("VERSION_NAME").get()
}