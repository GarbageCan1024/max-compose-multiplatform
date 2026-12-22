# MAX Compose Multiplatform

[English](README.md) | [简体中文](README.zh-CN.md)

AppLovin MAX for **Kotlin Multiplatform** on Android and iOS. Manage consent, ad loading, presentation and revenue callbacks in `commonMain`. Use Compose Multiplatform for Banner and Native views.

[Documentation](https://garbagecan1024.github.io/max-compose-multiplatform/) · [Installation](docs/guide/installation.md) · [Compatibility](docs/guide/compatibility.md)

## 1. Add the SDK

Include `google()` and `mavenCentral()` in `settings.gradle.kts` under `dependencyResolutionManagement.repositories`. Add the dependency to the shared module.

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:1.0.0")
    }
}
```

`max-cmp-compose` includes `max-cmp-core`. For KMP without Compose, use only `dev.garbage.max.cmp:max-cmp-core:1.0.0` in `commonMain`.

**Android R8** — Both AARs retain original class names and include consumer rules. Maven provides matching Kotlin sources. When the host enables R8, Gradle merges the rules automatically. No extra MAX CMP rules are required.

## 2. Configure the hosts

Prepare your MAX SDK key and a MAX ad unit ID for each format on each platform. The default consent flow also requires a Google application ID for each app and a privacy message configured in Google Privacy & messaging.

- **[Android](docs/guide/android.md)** — Call `installMaxAndroid` from `Application.onCreate()` through your shared module. Set `com.google.android.gms.ads.APPLICATION_ID` in the manifest for UMP.
- **[iOS](docs/guide/ios.md)** — Use a static framework with direct Xcode integration. Set `GADApplicationIdentifier` in the app's `Info.plist` for UMP. Before the first build, close Xcode and run the following command from the project root with your project path and module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

MAX and Google UMP versions come from the SDK. Install [mediation adapters](docs/guide/mediation.md) for the ad networks you enable.

## 3. Show a Banner in commonMain

Call `AppRoot` at the root of the foreground app. Supply the MAX SDK key, the current platform's Google application ID and `MaxAdUnitIds(android = androidBannerId, ios = iosBannerId)`. A single-platform app can supply just its own ID.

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

Initialize once per process. The default UMP flow updates consent and presents any required form before checking permission to start MAX. Keep the foreground host available until the form closes. `MaxBanner` waits for permission and viewport visibility. See [initialization](docs/guide/initialization.md) for manual loading and [placements](docs/guide/placements.md) for ID selection.

If initialization returns `Failed(Timeout)` or `Failed(NoHost)`, retry from the foreground using the [retry guide](docs/guide/initialization.md). The [publisher user ID](docs/guide/mediation.md) is optional and defaults to `null`. If you use one, wait for `MaxAds.updatePublisherId(id)` before preloading again. Pass `null` to clear it.

## Ad formats and settings

| Format | Shared API |
| --- | --- |
| [Banner, MREC and adaptive sizes](docs/guide/banner.md) | `MaxBanner` |
| [Interstitial and Rewarded](docs/guide/full-screen.md) | `MaxAds.fullScreen` with `MaxFormat.Interstitial` or `MaxFormat.Rewarded` |
| [Multiple full-screen units](docs/guide/full-screen.md) | `MaxAds.fullScreenPool` with a per-show reward callback |
| [Rewarded with an introduction](docs/guide/full-screen.md) | `MaxFormat.RewardedInterstitial` with a host-provided introduction and a MAX Rewarded unit |
| [App Open](docs/guide/app-open.md) | `MaxAppOpenCoordinator` |
| [Native layouts](docs/guide/native-layouts.md) and [feeds](docs/guide/native-feeds.md) | `MaxNativeAd` and `rememberMaxNativeFeed` |

For rewards, capture the account and a unique transaction ID before each `show` and grant once in its reward callback. Subscribe to revenue once at app level using `MaxAds.addRevenueListener`. Close the subscription in the owner's `finally` block.

[Consent, UMP testing and ATT](docs/guide/consent.md) · [Mediation and publisher settings](docs/guide/mediation.md) · [Revenue and diagnostics](docs/guide/diagnostics.md) · [Logging](docs/guide/logging.md) · [MAX limits](docs/guide/limitations.md)

## Compatibility

<!-- sdk-version-current:start -->

| MAX CMP | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| 1.0.0 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

Use JDK 17 and JVM target 17 for Android. The iOS targets are `iosArm64` and `iosSimulatorArm64`. Check [toolchain and adapter requirements](docs/guide/compatibility.md) before adding networks.

MAX CMP 1.0.0 uses the following native SDKs.

| Platform | AppLovin MAX | Google UMP | Dependency source |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Kotlin SwiftPM Import via `max-cmp-core` |

## Contributing

[Run the included apps](docs/guide/run-apps.md) · [Build and submit a pull request](CONTRIBUTING.md) · [Coding conventions](AGENTS.md)

## License

[Apache License 2.0](LICENSE)
