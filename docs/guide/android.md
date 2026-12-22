# Android setup

After [adding the SDK](./installation.md) to `shared`, make sure the Android app depends on that module with `implementation(project(":shared"))`. Gradle resolves MAX and Google UMP automatically.

## R8 obfuscation

The Android AARs for `max-cmp-core` and `max-cmp-compose` preserve the original class names and include R8 consumer rules. When the host enables R8, the Android Gradle plugin merges them automatically. No extra `-keep`, `-dontwarn` or copied rules files are required for MAX CMP. Maven also provides `-sources.jar` archives so you can navigate to the Kotlin source in Android Studio.

The host controls optimization of its own code. Follow each ad network’s instructions for any additional mediation adapters.

## Set the JVM target

Use JDK 17 and align the Java and Kotlin targets in the Android app.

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

In multi-window mode MAX CMP uses the most recently resumed, usable Activity. If it pauses or is destroyed, another resumed Activity can present. With no eligible Activity, wait for the app to resume before requesting a form or full-screen ad.

## Configure the manifest

Merge the application class into `AndroidManifest.xml`. For the default UMP flow, set the Google application ID for Android and pass the same value to `MaxConsentConfiguration.expectedGoogleAppId`.

```xml
<application android:name="com.example.app.AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

Add [mediation adapters](./mediation.md) and any advertising ID dependencies or manifest entries required by your networks. Once an Activity is in the foreground, [initialize MAX in commonMain](./initialization.md).
