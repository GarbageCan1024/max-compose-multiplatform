import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

kotlin {
    explicitApi()

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    swiftPMDependencies {
        iosMinimumDeploymentTarget.set(libs.versions.ios.sdk.get())
        discoverClangModulesImplicitly.set(false)
        swiftPackage(
            url = url("https://github.com/AppLovin/AppLovin-MAX-Swift-Package.git"),
            version = exact(libs.versions.max.ios.get()),
            products = listOf(product("AppLovinSDK")),
        )
        swiftPackage(
            url = url("https://github.com/googleads/swift-package-manager-google-user-messaging-platform.git"),
            version = exact(libs.versions.ump.ios.get()),
            products = listOf(product("GoogleUserMessagingPlatform")),
            importedClangModules = listOf("UserMessagingPlatform"),
        )
    }

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation { }

    android {
        namespace = "dev.garbage.max.cmp.core"
        compileSdk = libs.versions.android.compile.get().toInt()
        minSdk = libs.versions.android.min.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        optimization {
            consumerKeepRules.file("consumer-rules.pro")
        }
        withHostTest {}
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        val sdkMin = libs.versions.ios.sdk.get()
        target.binaries.all {
            if (this !is TestExecutable) {
                freeCompilerArgs += "-Xoverride-konan-properties=osVersionMin.ios_arm64=$sdkMin;osVersionMin.ios_simulator_arm64=$sdkMin"
            }
        }
    }

    sourceSets {
        commonMain.dependencies { api(libs.coroutines.core) } // StateFlow in the public API.
        androidMain.dependencies {
            implementation(libs.max.android)
            implementation(libs.ump.android)
            implementation(libs.coroutines.android)
        }
        getByName("androidHostTest").dependencies { implementation(libs.robolectric) }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
        }
    }
}

// Kotlin 2.5 derives the SwiftPM .def package from the group and project path
// without tracking them as inputs. Regenerate bindings after a coordinate change.
val swiftImportModule = "${project.group}${project.path}"
tasks.matching { it.name.startsWith("convertSyntheticImportProjectIntoDefFile") }.configureEach {
    inputs.property("swiftImportModule", swiftImportModule)
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    useJUnit()
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
}
apply(from = "../gradle/publish-library.gradle.kts")

if (providers.gradleProperty("centralRelease").map(String::toBoolean).getOrElse(false)) {
    mavenPublishing {
        publishToMavenCentral(automaticRelease = false)
        signAllPublications()
    }
}
