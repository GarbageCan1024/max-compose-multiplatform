# Installation

Check [compatibility](./compatibility.md) for your Kotlin, Compose and platform versions.

Prepare your MAX SDK key and a MAX ad unit ID for each format on each platform. The default consent flow also requires a Google application ID for each app and a privacy message configured in Google Privacy & messaging.

## Set up Gradle

Add the repositories to your existing dependency resolution settings.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

Add the SDK to the shared module used by your Android and iOS apps.

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:{{ sdkVersion }}")
    }
}
```

`max-cmp-compose` includes `max-cmp-core`. For KMP without Compose, use only `dev.garbage.max.cmp:max-cmp-core:{{ sdkVersion }}` in `commonMain`.

**Android obfuscation** — The SDK bundles its R8 consumer rules. Host apps need no additional ProGuard or R8 rules for MAX CMP.

## Connect the host apps

- **[Android](./android.md)** — Call `installMaxAndroid` from `Application.onCreate()` through your shared module. Set `com.google.android.gms.ads.APPLICATION_ID` in the manifest for UMP.
- **[iOS](./ios.md)** — Use a static framework with direct Xcode integration. Set `GADApplicationIdentifier` in the app's `Info.plist` for UMP. Before the first build, close Xcode and run the following command from the project root with your project path and module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Reopen Xcode and check that your app target links `KotlinMultiplatformLinkedPackage`. Keep Gradle Module Metadata enabled so Kotlin can resolve the native dependencies.

MAX and Google UMP versions come from the SDK. Install [mediation adapters](./mediation.md) for the ad networks you enable.

## Load an ad

Follow [initialization](./initialization.md) once per process, then [set up a placement](./placements.md) and [display a Banner](./banner.md). For test devices and regions, see [MAX and UMP testing](./consent.md).
