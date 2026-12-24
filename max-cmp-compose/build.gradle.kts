import com.vanniktech.maven.publish.JavadocJar
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

kotlin {
    explicitApi()
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation { }

    android {
        namespace = "dev.garbage.max.cmp.compose"
        compileSdk = libs.versions.android.compile.get().toInt()
        minSdk = libs.versions.android.min.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        optimization {
            consumerKeepRules.file("consumer-rules.pro")
        }
        androidResources { enable = true }
        withHostTest { isIncludeAndroidResources = true }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.compilerOptions {
            freeCompilerArgs.add("-Xklib-relative-path-base=${rootProject.projectDir.absolutePath}")
        }
        val sdkMin = libs.versions.ios.sdk.get()
        val testMin = libs.versions.ios.compose.test.get()
        target.binaries.all {
            val minimum = if (this is TestExecutable) testMin else sdkMin
            freeCompilerArgs += "-Xoverride-konan-properties=osVersionMin.ios_arm64=$minimum;osVersionMin.ios_simulator_arm64=$minimum"
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":max-cmp-core")) // Configuration and event types.
            api(libs.compose.runtime) // Composable annotation.
            api(libs.compose.ui) // Modifier in the public API.
            api(libs.compose.foundation) // LazyListState in the feed viewport API.
            implementation(libs.lifecycle.runtime)
        }
        androidMain.dependencies { implementation(libs.max.android) }
        getByName("androidHostTest").dependencies {
            implementation(libs.robolectric)
            implementation(libs.activity.compose)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
        }
    }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    // Each Robolectric host needs its own Compose frame dispatcher and main looper.
    forkEvery = 1
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
}

apply(from = "../gradle/publish-library.gradle.kts")

mavenPublishing {
    configureBasedOnAppliedPlugins(javadocJar = JavadocJar.Empty())
    if (providers.gradleProperty("centralRelease").map(String::toBoolean).getOrElse(false)) {
        publishToMavenCentral(automaticRelease = false)
        signAllPublications()
    }
}
