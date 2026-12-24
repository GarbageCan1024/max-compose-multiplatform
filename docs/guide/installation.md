# Installation

Check [compatibility](./compatibility.md) for your Kotlin, Compose and platform versions. You can [preview Native layouts](./native-layouts.md) without a key. To load ads, including test ads, prepare your MAX SDK key and a [MAX ad unit](./placements.md) for each platform and format.

## Set up Gradle

Add `google()` and `mavenCentral()` to `dependencyResolutionManagement.repositories` in `settings.gradle.kts`. Add one dependency to the shared module.

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:{{ sdkVersion }}")
    }
}
```

`max-cmp` includes `max-cmp-core`. For KMP without Compose, use only `io.github.garbagecan1024:max-cmp-core:{{ sdkVersion }}` in `commonMain`.

Both modules publish source code and an offline API reference. Extract the module’s `-javadoc.jar` and open `index.html` to browse common, Android and iOS APIs.

Both modules include MAX and Google UMP. Add [mediation adapters](./mediation.md) for the networks you enable.

## Configure the hosts

For the default UMP flow, configure a privacy message for each Google app and use that platform’s Google application ID.

- [Android](./android.md) — Register `installMaxAndroid` in `Application.onCreate()` and set the Google application ID in the manifest. The SDK includes R8 consumer rules.
- [iOS](./ios.md) — Integrate the static framework directly with Xcode and set `GADApplicationIdentifier` in `Info.plist`. Before the first build, close Xcode and run the following command with your own path and module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Reopen Xcode and check that the app target links `KotlinMultiplatformLinkedPackage`.

## Load an ad

Configure [test devices](./consent.md) before [initializing MAX](./initialization.md). Use a [Banner](./banner.md) to check your first placement.
