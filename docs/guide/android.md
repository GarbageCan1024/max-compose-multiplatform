# Android setup

After [adding the SDK](./installation.md) to `shared`, make sure the Android app depends on that module with `implementation(project(":shared"))`. Gradle resolves MAX and Google UMP automatically.

## Set the JVM target

This repository runs Gradle on JDK 21. Set both Java and Kotlin compilation targets to 17 in the Android app.

```kotlin
// androidApp/build.gradle.kts
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
```

In a shared module using `com.android.kotlin.multiplatform.library`, set `compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }` inside `kotlin { android { … } }`.

## Register the Android lifecycle

Expose a function in `shared/src/androidMain` so the app can register its `Application` without a direct SDK dependency. Replace `com.example.app` throughout with your package name.

```kotlin
// shared/src/androidMain/kotlin/com/example/app/AndroidHost.kt
package com.example.app

import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

fun configureAndroidHost(application: Application) {
    installMaxAndroid(application)
}
```

Call this function once in `Application.onCreate()` before the first Activity resumes. If your app has an `Application` subclass, add the call there.

```kotlin
// androidApp/src/main/kotlin/com/example/app/AdsApplication.kt
package com.example.app

import android.app.Application

class AdsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        configureAndroidHost(this)
    }
}
```

## Configure the manifest

Merge the application class into `AndroidManifest.xml`. For the default UMP flow, set the Google application ID for Android and pass the same value to `MaxConsentConfiguration.expectedGoogleAppId`.

```xml
<application android:name="com.example.app.AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

Add [mediation adapters](./mediation.md) and any advertising ID dependencies or manifest entries required by your networks. When an Activity is resumed, [initialize MAX in commonMain](./initialization.md).

## R8 obfuscation

Both SDK AARs retain their original class names and include consumer rules. Gradle merges them when the app enables R8. No extra MAX CMP rules are required. Check the requirements of any additional mediation adapters.
