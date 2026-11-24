import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}
apply<dev.garbage.max.cmp.gradle.MaxCmpIosPlugin>()

kotlin {
    android {
        namespace = "dev.garbage.max.cmp.app.shared"
        compileSdk = libs.versions.android.compile.get().toInt()
        minSdk = libs.versions.android.min.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        withHostTest {}
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.withType<TestExecutable>().configureEach {
            val minimum = libs.versions.ios.compose.test.get()
            freeCompilerArgs += "-Xoverride-konan-properties=osVersionMin.ios_arm64=$minimum;osVersionMin.ios_simulator_arm64=$minimum"
        }
        target.binaries.framework {
            baseName = "MaxCmpApp"
            isStatic = true
            binaryOption("bundleId", "dev.garbage.max.cmp.app.shared")
        }
    }
    sourceSets {
        commonTest.dependencies { implementation(libs.kotlin.test) }
        commonMain.dependencies {
            val coordinates = providers.gradleProperty("maxCmpAppCoordinates").orNull
            implementation(if (coordinates == null) project(":max-cmp-compose") else coordinates)
            implementation(libs.compose.runtime)
            implementation(libs.compose.ui)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.lifecycle.runtime)
        }
    }
}
