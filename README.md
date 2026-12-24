# MAX Compose Multiplatform

[![Maven Central · max-cmp](https://img.shields.io/badge/Maven%20Central-max--cmp-006D77)](https://central.sonatype.com/artifact/io.github.garbagecan1024/max-cmp)
[![Apache License 2.0](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
[![Verify](https://github.com/GarbageCan1024/max-compose-multiplatform/actions/workflows/verify.yml/badge.svg?branch=master)](https://github.com/GarbageCan1024/max-compose-multiplatform/actions/workflows/verify.yml)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white)](#compatibility)

[English](README.md) | [简体中文](README.zh-CN.md)

AppLovin MAX for **Kotlin Multiplatform** on Android and iOS. Manage consent, ad loading, presentation and revenue callbacks in `commonMain`. Use Compose Multiplatform for Banner and Native views.

[Documentation](https://garbagecan1024.github.io/max-compose-multiplatform/) · [Installation](docs/guide/installation.md) · [Compatibility](docs/guide/compatibility.md)

## 1. Add the SDK

Include `google()` and `mavenCentral()` in `settings.gradle.kts` under `dependencyResolutionManagement.repositories`. Add the dependency to the shared module.

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:1.0.0")
    }
}
```

`max-cmp` includes `max-cmp-core`. For KMP without Compose, use only `io.github.garbagecan1024:max-cmp-core:1.0.0` in `commonMain`.

The Android AARs include R8 consumer rules. No extra MAX CMP rules are required in the host app.

## 2. Configure the hosts

The SDK supplies MAX and Google UMP. Add [mediation adapters](docs/guide/mediation.md) for the networks you use. For the default UMP flow, configure a privacy message for each platform's Google app.

- [Android](docs/guide/android.md) — Call `installMaxAndroid` from `Application.onCreate()` and set the Google application ID in the manifest under `com.google.android.gms.ads.APPLICATION_ID`.
- [iOS](docs/guide/ios.md) — Use a static framework with direct Xcode integration and set `GADApplicationIdentifier` in `Info.plist`. Before the first build, close Xcode and run this command with your project path and module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

## 3. Show a Banner in commonMain

Call `AppRoot` in the foreground with your MAX SDK key, the current platform's Google application ID and [MAX ad unit IDs](docs/guide/placements.md). Use `MaxAdUnitIds(androidBannerId, iosBannerId)` for both platforms or supply just `android = androidBannerId` or `ios = iosBannerId`.

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.garbage.max.cmp.*
import dev.garbage.max.cmp.compose.MaxBanner

@Composable
fun AppRoot(sdkKey: String, googleAppId: String, bannerIds: MaxAdUnitIds) {
    LaunchedEffect(sdkKey, googleAppId) {
        MaxAds.initialize(
            MaxConfiguration(
                sdkKey = sdkKey,
                consent = MaxConsentConfiguration(expectedGoogleAppId = googleAppId),
            ),
        )
    }

    MaxBanner(placement = MaxPlacement("home_banner", bannerIds))
}
```

[Initialize](docs/guide/initialization.md) once per process. By default, UMP runs first and MAX starts when ad requests are allowed. The Banner loads once it has permission and is visible.

You can [preview Native layouts offline](docs/guide/native-layouts.md) without a MAX SDK key. Loading [test ads](docs/guide/consent.md) requires a valid SDK key and ad unit ID.

## Ad formats and settings

| Format | Shared API |
| --- | --- |
| [Banner, MREC and adaptive sizes](docs/guide/banner.md) | `MaxBanner` |
| [Interstitial and Rewarded](docs/guide/full-screen.md) | `MaxAds.fullScreen` with `MaxFormat.Interstitial` or `MaxFormat.Rewarded` |
| [Multiple full-screen units](docs/guide/full-screen.md) | `MaxAds.fullScreenPool` with a per-show reward callback |
| [Rewarded with an introduction](docs/guide/full-screen.md) | `MaxFormat.RewardedInterstitial` with a host-provided introduction and a MAX Rewarded unit |
| [App Open](docs/guide/app-open.md) | `MaxAppOpenCoordinator` |
| [Native layouts](docs/guide/native-layouts.md) and [feeds](docs/guide/native-feeds.md) | `MaxNativeAd` and `rememberMaxNativeFeed` |

[Consent, UMP testing and ATT](docs/guide/consent.md) · [Mediation and publisher settings](docs/guide/mediation.md) · [Revenue and diagnostics](docs/guide/diagnostics.md) · [Logging](docs/guide/logging.md) · [MAX limits](docs/guide/limitations.md)

## Compatibility

<!-- sdk-version-current:start -->

| MAX CMP | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| 1.0.0 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

This repository runs Gradle on JDK 21. Android modules target JVM 17. The iOS targets are `iosArm64` and `iosSimulatorArm64`. Check [toolchain and adapter requirements](docs/guide/compatibility.md) before adding networks.

MAX CMP 1.0.0 uses the following native SDKs.

| Platform | AppLovin MAX | Google UMP | Dependency source |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Kotlin SwiftPM Import via `max-cmp-core` |

## Contributing

[Run the included apps](docs/guide/run-apps.md) · [Build and submit a pull request](CONTRIBUTING.md) · [Coding conventions](AGENTS.md)

## Acknowledgments

Special thanks to [Meet Miyani](https://github.com/Meet-Miyani) for creating and open-sourcing [AdMob CMP](https://github.com/Meet-Miyani/admob-compose-multiplatform).
Its design inspired us to expose a shared Kotlin API for loading and showing ads in `commonMain` while delegating platform-specific behavior to the native MAX SDKs on Android and iOS.

## License

MAX Compose Multiplatform is licensed under the [Apache License 2.0](LICENSE).
AppLovin MAX, Google UMP and optional mediation SDKs have their own terms. See [NOTICE](NOTICE).
