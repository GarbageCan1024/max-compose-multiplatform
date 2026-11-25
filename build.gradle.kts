import java.io.StringReader
import java.util.Properties

buildscript {
    val sdkGroup = providers.gradleProperty("GROUP").get()
    val repositoryProperties = java.util.Properties().apply {
        load(java.io.StringReader(providers.fileContents(layout.projectDirectory.file("gradle.properties")).asText.get()))
    }
    val sdkVersion = checkNotNull(repositoryProperties.getProperty("VERSION_NAME")).trim()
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

val repositoryProperties = Properties().apply {
    load(StringReader(providers.fileContents(layout.projectDirectory.file("gradle.properties")).asText.get()))
}
val sdkVersion = checkNotNull(repositoryProperties.getProperty("VERSION_NAME")).trim()
require(sdkVersion.matches(Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"))) {
    "VERSION_NAME in root gradle.properties must be MAJOR.MINOR.PATCH."
}
require(providers.gradleProperty("VERSION_NAME").get() == sdkVersion) {
    "VERSION_NAME must match root gradle.properties. Edit that file and run ./gradlew syncVersion."
}

allprojects {
    group = providers.gradleProperty("GROUP").get()
    version = sdkVersion
}

tasks.register("publishLocal") {
    group = "publishing"
    description = "Publishes the SDK and iOS Gradle plugin to the local Maven repository for closed testing."
    dependsOn(
        ":max-cmp-core:publishToMavenLocal",
        ":max-cmp-compose:publishToMavenLocal",
        gradle.includedBuild("max-cmp-gradle-plugin").task(":publishToMavenLocal"),
    )
}

val syncVersion = tasks.register<Exec>("syncVersion") {
    group = "versioning"
    description = "Synchronizes README examples and iOS marketing version from root VERSION_NAME."
    workingDir(rootDir)
    commandLine("python3", "scripts/versioning.py", "sync")
}
val checkVersionConsistency = tasks.register<Exec>("checkVersionConsistency") {
    group = "verification"
    description = "Checks generated SDK versions without changing files."
    workingDir(rootDir)
    commandLine("python3", "scripts/versioning.py", "check")
    mustRunAfter(syncVersion)
}
val testVersionManagement = tasks.register<Exec>("testVersionManagement") {
    group = "verification"
    description = "Tests version synchronization and release version guards in temporary fixtures."
    workingDir(rootDir)
    commandLine("python3", "-B", "-m", "unittest", "discover", "-s", "scripts/tests", "-p", "test_*.py")
}
subprojects {
    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(checkVersionConsistency, testVersionManagement)
    }
}
