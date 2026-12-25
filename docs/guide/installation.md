# Installation

Check [Kotlin, Compose and platform compatibility](./compatibility.md). The examples use a KMP module named `shared`. Substitute your module name and project paths.

Building a Kotlin Android app without KMP? Follow the [Jetpack Compose or XML/View setup](./android.md#android-only-apps).

## Set up Gradle

Add `google()` and `mavenCentral()` to `dependencyResolutionManagement.repositories` in `settings.gradle.kts`. For Compose Multiplatform, add this dependency to `commonMain`.

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:{{ sdkVersion }}")
    }
}
```

`max-cmp` includes `max-cmp-core`. For KMP without Compose, use only `io.github.garbagecan1024:max-cmp-core:{{ sdkVersion }}`.

Both options include MAX and Google UMP. Add [mediation adapters](./mediation.md) for the networks you enable.

## Configure the hosts

For the default [UMP flow](./consent.md), configure a privacy message for each Google app and set its Google application ID on the corresponding platform.

- [Android](./android.md) — Call `installMaxAndroid` through the `androidMain` helper in `Application.onCreate()`. Set `com.google.android.gms.ads.APPLICATION_ID` in the manifest.
- [iOS](./ios.md) — Integrate the static framework directly with Xcode and set `GADApplicationIdentifier` in `Info.plist`. Before the first iOS build, close Xcode and run this command from the project root.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Reopen Xcode and check that the app target links `KotlinMultiplatformLinkedPackage`.

## Load an ad

You can [preview Native layouts](./native-layouts.md) without a key. To load test ads, configure [test devices](./consent.md), [initialize MAX](./initialization.md) with your MAX SDK key and create a [placement](./placements.md) with a MAX ad unit ID for the current platform and format. Try a [Banner](./banner.md) in Compose or an [interstitial](./full-screen.md) with either module.
