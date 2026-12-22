import groovy.json.JsonOutput
import java.io.StringReader
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.app)
    alias(libs.plugins.compose.compiler)
}

val appAdProperties = Properties().apply {
    val contents = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
        .asText.orElse("").get()
    load(StringReader(contents))
}
val appAdSettings = listOf(
    "SDK_KEY", "BANNER", "INTERSTITIAL", "REWARDED", "NATIVE", "APP_OPEN",
    "TEST_DEVICE_IDS", "UMP_APP_ID", "UMP_TEST_DEVICE_IDS",
).associateWith { appAdProperties.getProperty("MAX_APP_$it").orEmpty() }

android {
    namespace = "dev.garbage.max.cmp.app"
    compileSdk = libs.versions.android.compile.get().toInt()
    defaultConfig {
        applicationId = "dev.garbage.max.cmp.app"
        minSdk = libs.versions.android.min.get().toInt()
        targetSdk = libs.versions.android.target.get().toInt()
        versionCode = 1
        versionName = rootProject.version.toString()
        manifestPlaceholders["umpAppId"] = appAdSettings.getValue("UMP_APP_ID")
            .ifBlank { "ca-app-pub-3940256099942544~3347511713" }

        for ((name, value) in appAdSettings) {
            this@defaultConfig.buildConfigField("String", "MAX_APP_$name", JsonOutput.toJson(value))
        }
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        release {
            optimization { enable = true }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
dependencies {
    implementation(project(":shared"))
    implementation(libs.activity.compose)
    implementation(libs.compose.runtime)
}
