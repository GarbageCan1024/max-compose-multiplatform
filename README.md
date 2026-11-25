# MAX Compose Multiplatform

[English](README.md) | [简体中文](README.zh-CN.md)

AppLovin MAX integration for Kotlin Multiplatform and Compose Multiplatform on Android and iOS. Use one commonMain API for consent, preloading, native views, full-screen ads and revenue callbacks.

This SDK supports **Kotlin Multiplatform projects**. Add it to the shared module's `commonMain`; the Android and iOS host apps integrate that shared module. Standalone native Android and Swift/Objective-C app integrations are outside this project's supported scope.

[Documentation](https://garbagecan1024.github.io/max-compose-multiplatform/) · [Android setup](docs/guide/android.md) · [iOS / SPM](docs/guide/ios.md) · [UMP testing](docs/guide/consent.md)

## Features

| Format | Shared API | Rendering / presentation |
| --- | --- | --- |
| Banner / MREC / adaptive | `MaxBanner` | Compose-hosted MAX view |
| Interstitial | `MaxAds.fullScreen(MaxFormat.Interstitial, …)` | Host-triggered full-screen presentation |
| Rewarded | `MaxAds.fullScreen(MaxFormat.Rewarded, …)` | Reward event and presentation result |
| Rewarded introduction | `MaxFormat.RewardedInterstitial` | Host-owned dismissible introduction followed by a MAX Rewarded ad |
| App Open | `MaxAppOpenCoordinator` | Foreground scheduling approved by the host |
| Native | `MaxNativeAd`, `rememberMaxNativeFeed` | Shared layout DSL with MAX asset binding |

The SDK includes cancellable preloading, bounded retries, UMP and privacy options, explicit iOS ATT actions, mediation diagnostics, publisher configuration and impression-level revenue. Native clicks, media, privacy controls and impression tracking remain owned by MAX.

## Installation

Add the repositories and dependency to your KMP project:

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

```kotlin
// Your shared module's build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:1.0.0")
    }
}
```

`max-cmp-compose` includes `max-cmp-core`. A KMP project that does not use Compose can depend on `dev.garbage.max.cmp:max-cmp-core:1.0.0` in `commonMain` instead.

Apply the matching iOS Gradle plugin to shared modules that link standalone Kotlin/Native executables, including iOS tests:

```kotlin
plugins {
    id("dev.garbage.max.cmp.max-cmp-ios") version "1.0.0"
}
```

The plugin supplies checksum-verified MAX and UMP frameworks for those executable links. The Xcode app still links the Swift packages in the [iOS setup guide](docs/guide/ios.md). Keep the SDK and plugin versions equal.

Source-build requirements and PR checks are in [Contributing](CONTRIBUTING.md).

## Compatibility

Use the following compiler and library versions when integrating this release:

<!-- sdk-version-current:start -->

| MAX CMP / iOS Gradle plugin | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| 1.0.0 | 2.4.20 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

- The iOS artifacts contain Kotlin/Native and cinterop klibs. Start with Kotlin **2.4.20**; compatibility with arbitrary Kotlin compiler versions is not guaranteed. Use the same version for the Kotlin and Compose Compiler Gradle plugins. Compose Multiplatform is required by `max-cmp-compose`; `max-cmp-core` has no Compose dependency.
- The SDK uses coroutines **1.11.0**. Android compilation requires JDK **17** from any compatible vendor and Java/Kotlin targets set to **17**.
- iOS targets are `iosArm64` and `iosSimulatorArm64`. The included Xcode app deploys to **iOS 18.1**. This is an OS deployment target, not an Xcode version. Select Xcode according to the [Kotlin compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html), which lists Xcode **26.4** for Kotlin 2.4.20. Adapters may impose additional requirements.

Native SDK versions used by MAX CMP 1.0.0:

| Platform | AppLovin MAX | Google UMP | Supplied by |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Swift packages linked by the consuming Xcode app |

Keep the iOS packages at these exact versions. Maven artifacts provide the Kotlin wrapper and bindings; the app supplies the native binaries. The iOS Gradle plugin provides the same versions for standalone native tests and does not install mediation adapters into the app. When upgrading, update the wrapper, plugin and host packages as a compatible set.

## Quick start

Configure the [Android](docs/guide/android.md) and [iOS / SPM](docs/guide/ios.md) hosts first. From a foreground coroutine in shared code, initialize once per process:

```kotlin
import dev.garbage.max.cmp.*

MaxAds.initialize(
    MaxConfiguration(
        sdkKey = hostSdkKey,
        consent = MaxConsentConfiguration(
            mode = MaxConsentMode.GatherBeforeInitialize,
            expectedGoogleAppId = hostGoogleAppId,
        ),
    ),
)
```

The host supplies the MAX SDK key and current-platform Google app ID. The default UMP flow completes the required form and checks permission before MAX starts. Wait for `MaxInitializationState.Ready` and `MaxAds.canRequestAds` before loading ads. See [initialization and ownership](docs/guide/initialization.md).

## Usage guides

- [Placements and single-platform IDs](docs/guide/placements.md)
- [Full-screen ads and preloading](docs/guide/full-screen.md)
- [Banner and refresh](docs/guide/banner.md)
- [Custom Native layouts](docs/guide/native-layouts.md)
- [Native feeds and manual preloading](docs/guide/native-feeds.md)
- [App Open scheduling](docs/guide/app-open.md)
- [Consent, UMP testing and ATT](docs/guide/consent.md)
- [Mediation and publisher settings](docs/guide/mediation.md)
- [Revenue, diagnostics and injection](docs/guide/diagnostics.md)
- [Logging](docs/guide/logging.md)
- [Run the included apps](docs/guide/run-apps.md)
- [MAX capabilities and device checks](docs/guide/limitations.md)

## Contributing

Issues and pull requests are welcome. See [Contributing](CONTRIBUTING.md) for source builds, PR checks and maintainer release access, and [AGENTS.md](AGENTS.md) for repository implementation conventions.

## License

[Apache License 2.0](LICENSE).
