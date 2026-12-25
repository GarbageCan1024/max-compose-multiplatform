# Android setup

For KMP, [add the SDK](./installation.md) to `shared` and include `implementation(project(":shared"))` in the Android app’s dependencies. Gradle resolves MAX and Google UMP automatically.

For a Kotlin app without KMP, go to [Android-only apps](#android-only-apps).

## Set the JVM target

Set the Android app’s Java and Kotlin compilation targets to 17.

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

Expose this function in `shared/src/androidMain` so the app can register its `Application` without a direct SDK dependency. Replace `com.example.app` with your package name.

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

Register your application class in `AndroidManifest.xml`. For the default UMP flow, set the Google application ID for Android. If you use `MaxConsentConfiguration.expectedGoogleAppId`, pass the same ID.

```xml
<application android:name="com.example.app.AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

Add [mediation adapters](./mediation.md) and any advertising ID dependencies or manifest entries required by your networks. When an Activity is resumed, [initialize MAX in commonMain](./initialization.md).

## R8 obfuscation

Both SDK AARs ship unobfuscated with R8 consumer rules. Gradle merges the rules automatically when your app enables R8. Only add rules required by your mediation adapters.

## Android-only apps

Use the Android app module directly. Skip the `shared` module, the `androidMain` helper and all iOS steps. Set [minSdk to 26 or higher](./compatibility.md), target [JVM 17](#set-the-jvm-target) and include `google()` and `mavenCentral()` in `dependencyResolutionManagement.repositories` in `settings.gradle.kts`.

### Choose one dependency

In `app/build.gradle.kts`, add one dependency to the app’s regular `dependencies` block. Gradle selects the Android AAR and brings in MAX and UMP. Add any [mediation adapters](./mediation.md) separately.

::: code-group

```kotlin [Jetpack Compose]
dependencies {
    implementation("io.github.garbagecan1024:max-cmp:{{ sdkVersion }}")
}
```

```kotlin [XML/View]
dependencies {
    implementation("io.github.garbagecan1024:max-cmp-core:{{ sdkVersion }}")
}
```

:::

- **Jetpack Compose** — `max-cmp` includes `max-cmp-core`. Keep your existing Jetpack Compose setup and Kotlin Compose compiler plugin. Neither the KMP nor the Compose Multiplatform Gradle plugin is required.
- **XML/View** — `max-cmp-core` supports full-screen ads and Banner views without Compose. For a mixed UI with `ComposeView`, enable Compose and use `max-cmp` instead.

### Register and initialize MAX

Call `installMaxAndroid(this)` once in your existing `Application.onCreate()`, or register the class below using [the manifest example](#configure-the-manifest). Use your own package name. For the default [UMP flow](./consent.md), configure the Google app ID and privacy message for this Android app.

```kotlin
package com.example.app

import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

class AdsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installMaxAndroid(this)
    }
}
```

Both UI paths can use the following helper. It assumes AndroidX `ComponentActivity` and Lifecycle (`androidx.activity:activity` and `androidx.lifecycle:lifecycle-runtime-ktx`). Call `startMax(sdkKey, ::onAdError)` once from your entry Activity’s `onCreate()` or when the SDK key arrives. Supply your own `onAdError(MaxAdError)` callback. The helper waits for the foreground Activity before [initializing MAX](./initialization.md).

```kotlin
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.garbage.max.cmp.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

fun ComponentActivity.startMax(sdkKey: String, onFailure: (MaxAdError) -> Unit) {
    lifecycleScope.launch {
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        val result = MaxAds.initialize(MaxConfiguration(sdkKey = sdkKey))
        if (result is MaxInitializationState.Failed) onFailure(result.error)
    }
}
```

MAX starts once per process after UMP allows requests. For manual loads, including [interstitial and rewarded ads](./full-screen.md), wait for `MaxAds.canRequestAds.value` to be true. Only the Android [ad unit ID](./placements.md) is required.

### Jetpack Compose

Call `HomeBanner(bannerId)` in your existing Compose UI. [Banner](./banner.md) and [Native](./native-layouts.md) components observe request permission automatically. Use a separate MAX ad unit ID for each format.

```kotlin
import androidx.compose.runtime.Composable
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxBanner

@Composable
fun HomeBanner(bannerId: String) {
    MaxBanner(
        placement = MaxPlacement("home_banner", MaxAdUnitIds(android = bannerId)),
    )
}
```

### XML and Views

Reserve a dedicated container for a standard 320 × 50 dp Banner. After `setContentView(...)`, call `bindHomeBanner(requireNotNull(findViewById(R.id.banner_slot)), bannerId)` once in `onCreate()`.

```xml
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/banner_slot"
    android:layout_width="320dp"
    android:layout_height="50dp" />
```

```kotlin
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.garbage.max.cmp.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

fun ComponentActivity.bindHomeBanner(slot: FrameLayout, bannerId: String) {
    val placement = MaxPlacement("home_banner", MaxAdUnitIds(android = bannerId))
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            combine(MaxAds.canRequestAds, MaxAds.adInventoryRevision) { allowed, revision ->
                if (allowed) revision else null
            }.collectLatest { revision ->
                if (revision == null) return@collectLatest
                val banner = openMaxBannerController(slot.context, placement)
                try {
                    banner.setVisible(true)
                    banner.views.collect { view ->
                        slot.removeAllViews()
                        if (view != null) slot.addView(view)
                    }
                } finally {
                    slot.removeAllViews()
                    banner.close()
                }
            }
        }
    }
}
```

A visible, attached Banner loads automatically. The example observes replacement views and closes the controller when the Activity pauses, permission changes or the SDK invalidates cached ads. If the slot can be hidden while the Activity is resumed, forward visibility changes to `banner.setVisible(...)` as well. For other sizes, pass the measured width in dp through [`MaxBannerConfiguration`](./banner.md).

### Native ads in XML

Set the MAX Native ad unit to [manual binding](./native-layouts.md). Choose one rendering path.

**With Compose** — Use `max-cmp` and add an `androidx.compose.ui.platform.ComposeView` to the XML layout. Call this helper with that view and a MAX Native unit ID in the Activity or Fragment view.

```kotlin
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxNativeAd

fun bindNative(slot: ComposeView, nativeId: String) {
    val placement = MaxPlacement("home_native", MaxAdUnitIds(android = nativeId))
    slot.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    slot.setContent { MaxNativeAd(placement = placement) }
}
```

**Without Compose** — `max-cmp-core` exposes a low-level binding reserved for SDK view implementations. It requires `@OptIn(MaxPlatformViewApi::class)`.

1. When requests are allowed, create a [Native pool](./native-feeds.md#manual-preloading) with `MaxNativePool(placement)`. In a coroutine, call `pool.preload(1)`, then `pool.take()`. If it returns `null`, leave the slot empty.
2. On the main thread, call `val binding = createMaxNativeView(context, lease, MaxNativeLayout.Card)`. Attach `binding.view` to one container. MAX handles assets, clicks and impressions.
3. On disposal, remove the view and call `binding.close()`. Release the lease with `lease.close()` in `finally`, even if the view never attached. Close the pool with `pool.close()` when its owner leaves.
