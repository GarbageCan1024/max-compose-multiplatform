# MAX Compose Multiplatform

[![Maven Central · max-cmp](https://img.shields.io/maven-central/v/io.github.garbagecan1024/max-cmp?strategy=releaseProperty&label=Maven%20Central&color=006D77)](https://central.sonatype.com/artifact/io.github.garbagecan1024/max-cmp)
[![Apache License 2.0](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
[![Verify](https://github.com/GarbageCan1024/max-compose-multiplatform/actions/workflows/verify.yml/badge.svg?branch=master)](https://github.com/GarbageCan1024/max-compose-multiplatform/actions/workflows/verify.yml)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white)](#compatibility)

[English](README.md) | [简体中文](README.zh-CN.md)

AppLovin MAX for **Kotlin Multiplatform** on Android and iOS. Manage consent, ad loading, presentation and revenue callbacks in `commonMain`. Use Compose Multiplatform for Banner and Native views.

[Documentation](https://garbagecan1024.github.io/max-compose-multiplatform/) · [API reference](https://garbagecan1024.github.io/max-compose-multiplatform/api/) · [Installation](docs/guide/installation.md) · [Compatibility](docs/guide/compatibility.md)

## 1. Add the SDK

Include `google()` and `mavenCentral()` in `settings.gradle.kts` under `dependencyResolutionManagement.repositories`. Add the dependency to the shared module.

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:1.0.1")
    }
}
```

`max-cmp` includes `max-cmp-core`. For KMP without Compose, use only `io.github.garbagecan1024:max-cmp-core:1.0.1` in `commonMain`.

## 2. Configure the hosts

Both modules include AppLovin MAX and Google UMP. Add [adapters](docs/guide/mediation.md) for the networks you mediate. For the default UMP flow, configure a privacy message for each platform's Google app.

- [Android](docs/guide/android.md) — Wrap `installMaxAndroid(application)` in a function in `shared/src/androidMain`. Call it from `Application.onCreate()`. Set `com.google.android.gms.ads.APPLICATION_ID` in the manifest. The AARs include all required MAX CMP consumer rules for R8.
- [iOS](docs/guide/ios.md) — Integrate the static framework directly with Xcode and set `GADApplicationIdentifier` in `Info.plist`. Kotlin links MAX and UMP through the generated Swift package. Before the first build, close Xcode and run the following command with your project path and module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

## 3. Show a Banner in commonMain

Call `AppRoot` above your navigation host when the app is in the foreground. For [test ads](docs/guide/consent.md#test-max-ad-delivery), configure test devices before initialization. Without a MAX SDK key, you can [preview Native layouts offline](docs/guide/native-layouts.md#offline-preview).

| Argument | Value |
| --- | --- |
| `sdkKey` | Your AppLovin MAX SDK key. |
| `googleAppId` | The Google application ID from the current platform’s manifest or `Info.plist`. |
| `bannerIds` | [MAX Banner ad unit IDs](docs/guide/placements.md). Use `MaxAdUnitIds(androidBannerId, iosBannerId)` for both platforms or supply just `android = androidBannerId` or `ios = iosBannerId`. |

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

MAX [initializes](docs/guide/initialization.md) once per process after UMP allows ad requests. A visible `MaxBanner` loads automatically when the SDK is ready.

## Android-only apps

For a Kotlin Android app, put one dependency from step 1 in the regular `dependencies` block of `app/build.gradle.kts`. You can skip the KMP plugin, `shared` module and iOS setup.

- **Jetpack Compose** — Use `max-cmp` for `MaxBanner` and `MaxNativeAd`. The example above accepts `MaxAdUnitIds(android = bannerId)`.
- **XML/View** — Use `max-cmp-core` for full-screen ads and `openMaxBannerController` without Compose. For Native ads, see the [View integration options](docs/guide/android.md#native-ads-in-xml).

Call `installMaxAndroid(this)` directly in `Application.onCreate()`. Follow the [Android-only guide](docs/guide/android.md#android-only-apps) for manifest setup, foreground initialization and view cleanup.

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
| 1.0.1 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

Android targets JVM 17. The iOS targets are `iosArm64` and `iosSimulatorArm64`. Check [toolchain and adapter requirements](docs/guide/compatibility.md) before adding networks.

MAX CMP 1.0.1 uses the following native SDKs.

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
