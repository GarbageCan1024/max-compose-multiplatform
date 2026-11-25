# Android setup {#android-setup}

Use JDK 17 and align the Android app's Java and Kotlin compilation targets:

```kotlin
// Android app module's build.gradle.kts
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

In a shared module using `com.android.kotlin.multiplatform.library`, set `compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }` inside `kotlin { android { … } }`. That Android target setting controls Kotlin and any enabled Java compilation. The SDK artifacts target JVM 17; JDK vendor is unrestricted.

Install the Android host in `Application.onCreate`, before the first Activity resumes. Merge the Application and Google UMP app ID into your manifest:

```kotlin
import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

class AdsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installMaxAndroid(this)
    }
}
```

```xml
<application android:name=".AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

Replace the Google application ID with your Android app's ID when using UMP. It is different from the MAX SDK key and ad unit IDs. The SDK supplies MAX 13.6.4 and Google UMP 4.0.0; install mediation adapters separately. Add any advertising-ID dependency and network-specific manifest entries required by your selected adapters.
