import java.io.StringReader
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
    alias(libs.plugins.maven.publish)
}

// Included builds do not inherit the enclosing build's gradle.properties.
val repositoryProperties = Properties().apply {
    load(StringReader(providers.fileContents(layout.projectDirectory.file("../gradle.properties")).asText.get()))
}
val sdkVersion = checkNotNull(repositoryProperties.getProperty("VERSION_NAME")).trim()
require(sdkVersion.matches(Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"))) {
    "VERSION_NAME in root gradle.properties must be MAJOR.MINOR.PATCH."
}
require(providers.gradleProperty("VERSION_NAME").orNull?.let { it == sdkVersion } != false) {
    "VERSION_NAME must match root gradle.properties. Edit that file and run ./gradlew syncVersion."
}
group = providers.gradleProperty("GROUP").orElse(repositoryProperties.getProperty("GROUP")).get()
version = sdkVersion

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    compileOnly(libs.kotlin.gradle)
    testImplementation(libs.kotlin.gradle)
    testImplementation(libs.kotlin.test.junit)
}

gradlePlugin {
    plugins {
        create("maxCmpIos") {
            id = "${project.group}.max-cmp-ios"
            implementationClass = "dev.garbage.max.cmp.gradle.MaxCmpIosPlugin"
            displayName = "MAX CMP iOS"
            description = "Supplies AppLovin MAX to Kotlin/Native test executables."
        }
    }
}

val nativeMetadata = tasks.register<WriteProperties>("writeNativeMetadata") {
    destinationFile.set(layout.buildDirectory.file("generated/max-cmp/max-cmp-ios.properties"))
    property("max.version", libs.versions.max.ios.get())
    property("max.sha256", libs.versions.ios.checksum.get())
    property("ump.version", libs.versions.ump.ios.get())
    property("ump.sha256", libs.versions.ump.checksum.get())
}
sourceSets.main {
    resources.srcDir(nativeMetadata.map { it.destinationFile.get().asFile.parentFile })
}

apply(from = "../gradle/publish-library.gradle.kts")

if (providers.gradleProperty("centralRelease").map(String::toBoolean).getOrElse(false)) {
    mavenPublishing {
        publishToMavenCentral(automaticRelease = false)
        signAllPublications()
    }
}
