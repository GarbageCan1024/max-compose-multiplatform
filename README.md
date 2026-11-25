# MAX Compose Multiplatform

[English](README.md) | [简体中文](README.zh-CN.md)

AppLovin MAX integration for Kotlin Multiplatform and Compose Multiplatform on Android and iOS. Use one commonMain API for consent, preloading, native views, full-screen ads and revenue callbacks.

This SDK supports **Kotlin Multiplatform projects**. Add it to the shared module's `commonMain`; the Android and iOS host apps integrate that shared module. Standalone native Android and Swift/Objective-C app integrations are outside this project's supported scope.

[Install](#installation) · [Compatibility](#compatibility) · [iOS / SPM](#ios-setup) · [Initialize](#initialization) · [Ad formats](#full-screen-ads) · [Native](#native-layouts) · [UMP testing](#consent-and-ump-testing) · [Contribute](CONTRIBUTING.md)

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

The plugin supplies checksum-verified MAX and UMP frameworks for those executable links. The Xcode app still links the Swift packages listed below. Keep the SDK and plugin versions equal.

Source-build requirements and PR checks are in [Contributing](CONTRIBUTING.md).

<a id="compatibility"></a>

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

## Android setup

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

<a id="ios-setup"></a>

## iOS setup with Swift Package Manager

In a KMP project, the shared module consumes the wrapper through Gradle and includes it in its Kotlin framework. The iOS host links that framework and the MAX/UMP Swift packages below. SPM supplies the native dependencies; the wrapper itself is consumed through the shared KMP module.

### Link the shared Kotlin framework

If the host already integrates its shared framework, keep that integration. For direct Xcode integration, configure the shared module as a static framework:

```kotlin
// shared/build.gradle.kts: inside kotlin { ... }
listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
    target.binaries.framework {
        baseName = "Shared"
        isStatic = true
    }
}
```

In the app target's **Build Phases**, add a Run Script before **Compile Sources**, with **Based on dependency analysis** unchecked:

```sh
set -eu
cd "$SRCROOT/.."
./gradlew :shared:embedAndSignAppleFrameworkForXcode
```

This path assumes the Xcode project is in `iosApp/` next to `shared/`. Adjust it for your layout. Set **User Script Sandboxing** to **No** for this Gradle build phase and make the existing JDK 17 available to Xcode. Do not add a second shared-framework integration if the host already has one. See [Kotlin direct integration](https://kotlinlang.org/docs/multiplatform/multiplatform-direct-integration.html).

The framework name `Shared` is used in the Swift example below; use your own name when importing it. The included app uses `MaxCmpApp`.

### Add MAX and UMP

In Xcode, choose **File > Add Package Dependencies…**, enter each repository URL below, select **Exact Version**, and add its **Product to the application target**. Both native libraries are required by the wrapper, including when the host manages consent itself.

| Package | Repository URL | Exact Version | Product |
| --- | --- | --- | --- |
| AppLovin MAX | [AppLovin/AppLovin-MAX-Swift-Package](https://github.com/AppLovin/AppLovin-MAX-Swift-Package.git) | `13.7.0` | `AppLovinSDK` |
| Google UMP | [googleads/swift-package-manager-google-user-messaging-platform](https://github.com/googleads/swift-package-manager-google-user-messaging-platform.git) | `3.1.0` | `GoogleUserMessagingPlatform` |

Keep MAX and all MAX adapters under SPM. Remove duplicate installations of those components through CocoaPods or manual XCFrameworks. SPM can share transitive dependencies with the explicit MAX/UMP pins above; do not add another copy of a network SDK. Keep the app's `Package.resolved` to reproduce the selected versions. [MAX SPM setup](https://github.com/AppLovin/AppLovin-MAX-Swift-Package#installation) · [UMP setup](https://developers.google.com/admob/ios/privacy)

### Configure the application target

Apply these settings to both Debug and Release, preserving inherited values:

| Xcode setting | Value |
| --- | --- |
| Other Linker Flags | `$(inherited) -ObjC -framework JavaScriptCore` |
| Runpath Search Paths | `$(inherited) @executable_path/Frameworks` |
| Always Embed Swift Standard Libraries | `YES` |
| iOS Deployment Target | At least `15.0`, or the higher minimum required by your adapters; included app: `18.1` |

Set the Google application ID for UMP and the Compose frame-duration option in the **app's** Info.plist:

```xml
<key>GADApplicationIdentifier</key>
<string>ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy</string>
<key>CADisableMinimumFrameDurationOnPhone</key>
<true/>
```

Use the **iOS Google application ID** (`ca-app-pub-…~…`), not a Google ad unit ID (`ca-app-pub-…/…`), MAX SDK key or MAX unit. Configure the privacy message for that app in Google's Privacy & messaging console. Pass the same ID as `MaxConsentConfiguration.expectedGoogleAppId` in [initialization](#initialization). UMP is separate from the Google mediation adapter; installing UMP alone does not enable Google ads.

If the app presents ATT, provide a localized `NSUserTrackingUsageDescription` explaining its use. ATT is an explicit host action through the SDK, not an automatic side effect of adding a package. Add the [SKAdNetwork IDs](https://support.applovin.com/en/max/ios/overview/skadnetwork), supported orientations and other metadata required by the networks you enable. Select your signing Team and Bundle Identifier for device runs.

Initialize through `MaxAds.initialize` once per process. The default UMP flow completes the required form and checks request permission before starting MAX. Do not also initialize MAX or run a second consent flow in AppDelegate. See [UMP testing](#consent-and-ump-testing) for test geography and hashed device IDs.

### Add mediation adapters

For each selected network, add its **AppLovin MAX adapter package** to the same app target, using **Exact Version** and the adapter Product. SPM brings in that adapter's certified network SDK. These example pins have compatible manifest constraints with MAX **13.7.0** and UMP **3.1.0**:

| Network / SPM repository | Exact Version (SPM tag) | Adapter version | Network SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

The encoded SPM tag is different from the adapter version: enter `13120000.0.0`, not `13.12.0.0`, in Xcode. The pinned manifests for [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google/blob/13120000.0.0/Package.swift), [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds/blob/4220000.0.0/Package.swift) and [Meta](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta/blob/6220100.0.0/Package.swift) each allow MAX `13.0.0..<14.0.0`. Google's network package also allows UMP 3.1.0. These are dependency-compatibility examples, not a guarantee of live fill or device validation for every network.

Install only the networks you use. For other networks or versions, consult the [official adapter directory](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager), the adapter's Releases page and its tagged `Package.swift`. Check the MAX version range, certified network SDK, iOS minimum and Xcode requirements before selecting a tag. Use release tags rather than a moving branch.

Enable those networks and configure their credentials and ad units in the MAX dashboard. Complete each network's host settings, including any application IDs, privacy configuration and SKAdNetwork entries. Adapter installation alone does not complete dashboard setup. The shared `MaxPlacement` continues to use a **MAX ad unit ID**.

### Google-mediated Native ads

If a Native placement can serve Google ads, install the Google adapter above and add its resolved `GoogleMobileAds` product to the app target for the Swift import below. Supply a fresh Google `NativeAdView` (Objective-C: `GADNativeAdView`) before the first Native preload, on the main thread. Expose the factory through your shared module so the app does not need the wrapper's APIs exported to Swift:

```kotlin
// shared/src/iosMain/kotlin/GoogleNativeHost.kt
import dev.garbage.max.cmp.setMaxIosGoogleNativeContainerFactory
import platform.UIKit.UIView

fun configureGoogleNativeHost(factory: (String) -> UIView?) {
    setMaxIosGoogleNativeContainerFactory { placement -> factory(placement.id) }
}
```

```swift
import Shared
import GoogleMobileAds

// Call once on the main thread, before creating the Compose screen that loads ads.
GoogleNativeHostKt.configureGoogleNativeHost { placementId in
    guard placementId == "feed_native" else { return nil }
    return NativeAdView(frame: .zero)
}
```

Replace `feed_native` with your shared `MaxPlacement.id` and cover every placement that may serve Google Native ads. Return nil for other placements; do not reuse a view instance. The wrapper binds the layout's assets inside this container; MAX and the adapter retain responsibility for clicks and impression tracking. [MAX Native integration](https://support.applovin.com/en/max/ios/ad-formats/native-ads)

### Check the integration

Build for an Apple Silicon simulator and a signed iOS device. After initialization, inspect `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `MaxAds.showMediationDebugger()` to check installed adapter/SDK versions and network configuration. Use MAX test mode and your own MAX units for ad tests; follow [Run the included apps](#run-the-apps) for local host settings.

| Symptom | Check |
| --- | --- |
| Undefined AppLovin or UMP symbols in the Xcode app | Required package Products are linked to the app target, including UMP when consent is app-managed. |
| Undefined native symbols only in Kotlin/Native tests | Apply the matching iOS Gradle plugin; Xcode package linkage does not supply a standalone test executable. |
| SPM cannot resolve versions | Check the encoded adapter tag and every native SDK constraint; keep MAX/UMP at the pinned versions instead of changing one dependency independently. |
| UMP reports an app-ID error or no expected form | Check the built app's `GADApplicationIdentifier`, configured privacy message, region and UMP test-device settings. |

Verify live delivery, Native interactions, revenue and rewarded callbacks on physical devices for every enabled network. Package resolution and a successful build alone do not validate those callbacks.

## Initialization

Create a stable configuration from host settings and initialize once from a foreground coroutine. All screens share the same process-wide MAX session:

```kotlin
import androidx.compose.runtime.*
import dev.garbage.max.cmp.*
import dev.garbage.max.cmp.compose.*

@Composable
fun AdsRoot(configuration: MaxConfiguration, content: @Composable () -> Unit) {
    val manager: MaxAdManager = MaxAds
    LaunchedEffect(manager, configuration) {
        manager.initialize(configuration)
    }
    CompositionLocalProvider(LocalMaxAdSource provides manager) {
        content()
    }
}

val configuration = MaxConfiguration(
    sdkKey = hostSdkKey,
    consent = MaxConsentConfiguration(
        mode = MaxConsentMode.GatherBeforeInitialize,
        expectedGoogleAppId = hostGoogleAppId,
    ),
)
```

`hostSdkKey` and `hostGoogleAppId` are app-supplied values. `expectedGoogleAppId` validates the native declaration. Ad-dependent actions should wait for `MaxInitializationState.Ready` and `MaxAds.canRequestAds`; Compose ad views already observe request admission.

With the default direct UMP flow, initialization updates consent, shows a form if required, waits for its completion and checks UMP's `canRequestAds` before starting MAX. `startFromStoredConsent` defaults to false; enabling it explicitly allows startup from valid stored permission after the current information request begins. A later withdrawal blocks loads and invalidates cached inventory. Initialization alone does not preload every placement.

Native noninteractive initialization has a 40-second callback bound. Retry a timeout with the same configuration and startup options; the wrapper awaits the original native initialization. MAX-managed interactive consent has no such UI deadline. Keep a foreground Activity/scene available.

## Placements

Create a MAX unit for each native format/platform and give each logical placement a stable ID:

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

Only the running platform's ad unit ID is required and validated when used. Dual-platform positional/named calls remain supported. Missing current-platform IDs fail before native requests; there is no fallback to the other platform. The local placement `id` is distinct from the optional MAX `placement` string and `customData`.

<a id="full-screen-ads"></a>

## Full-screen ads and preloading

Call controller APIs from coroutines after initialization. Keep one controller per format/unit, preload in advance, and present at an appropriate host-controlled opportunity:

```kotlin
val rewarded = MaxAds.fullScreen(
    MaxFormat.Rewarded,
    reward,
    MaxPreloadPolicy(attempts = 2, reloadAfterDisplay = true),
    onEvent = { event ->
        if (event is MaxAdEvent.RewardEarned) grantReward(event.reward)
    },
)
rewarded.load() // Preload; retain this controller for the placement.

// Later, from a host-approved user action:
if (rewarded.availability().isReady) {
    rewarded.show(MaxFullScreenShowOptions(placement = "reward-screen"))
}

// When the placement owner ends:
rewarded.close()
```

`grantReward` is the host's reward action. Choose one reward-granting path: `RewardEarned` also handles late rewards, while the result of `show()` can contain the same reward. Do not grant from both. Interstitial and App Open use their respective `MaxFormat` values. For `MaxFormat.RewardedInterstitial`, the host presents a dismissible introduction and calls show only after acceptance; the native ad uses a MAX Rewarded unit.

| Preload setting | Behavior |
| --- | --- |
| `attempts = 2` | Initial request plus at most one retry for transient network/internal/timeout failures; not two cached ads. |
| `reloadAfterDisplay = true` | Preloads after normal dismissal, then waits for another explicit show. Default is false. |
| Timeout | Default 30 seconds for the whole load sequence, including retries and backoff. |
| Retry backoff | Default first delay 2 seconds, multiplier 2, cap 30 seconds. No-fill, configuration and consent failures end the sequence. |
| `lifetime = null` | Inherits one hour, or four hours for App Open; MAX may expire sooner. |
| `cancelPreload()` | Invalidates owned inventory and already queued requests; during presentation it suppresses refill. |

`MaxRetryBackoff` customizes delay growth. Attempts must be positive; delays must be positive and finite, with maximum delay at least the initial delay and multiplier at least 1. `LoadFailed` describes the final outcome; per-attempt failures are available in telemetry. Reward/revenue callbacks retain their original presentation owner for at least 30 seconds by default, independently of refill. Use `MaxAds.fullScreenPool` to combine distinct native units when a placement requires multiple cached ads.

## Banner

```kotlin
MaxBanner(
    placement = homeBanner,
    size = MaxBannerSize.AnchoredAdaptive,
    visible = homeIsVisible,
    refreshKey = manualRefreshCount,
)
```

Use `Standard`, `MediumRectangle`, `AnchoredAdaptive` or `InlineAdaptive`. Compose measures available width and owns the view/controller lifecycle. Native automatic refresh runs only while the host is resumed and at least half the banner is visible. Set `visible = false` for navigation or overlays that hide it.

Increment `refreshKey` to request a manual refresh. UI refreshes queue through active loads and hidden periods. For a host timer, use `refreshInterval` between 30 and 120 seconds. `MaxBannerConfiguration` exposes attempts, total load timeout, retry backoff and telemetry tags. A failed refresh preserves the displayed creative; a timed-out native view is retired and replaced when eligible. Controller `refresh()` is an explicit preload operation and may run while hidden; `enqueueRefresh()` waits for visibility.

For platform-view interop within a KMP app, use `openMaxBannerController`, observe `views` for replacements, and close the controller when its owner ends.

## Native layouts

Use `MaxNativeAd(placement)` for a built-in card, or declare a layout in `commonMain`:

```kotlin
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import dev.garbage.max.cmp.nativead.*

val nativeLayout = maxNativeAdLayout(gapDp = 8) {
    row(gapDp = 8) {
        asset(MaxNativeAsset.Icon)
        column(gapDp = 2) {
            attribution("Sponsored")
            asset(MaxNativeAsset.Title,
                textStyle = MaxNativeTextStyle(sizeSp = 17, bold = true, maxLines = 2))
            asset(MaxNativeAsset.Advertiser)
        }
        asset(MaxNativeAsset.PrivacyOptions)
    }
    asset(MaxNativeAsset.Media)
    asset(MaxNativeAsset.Body)
    asset(MaxNativeAsset.CallToAction)
}

// In composition, after configuring the placement:
MaxNativeAd(articleNative, nativeLayout, Modifier.fillMaxWidth())
```

Remember the layout instance when retaining mounted views. Include a title, localized ad attribution and privacy-options slot; each asset may occur only once. The privacy target reserves at least 32 logical units. Give the composable bounded width and enough height; optional missing assets are omitted and a layout that cannot fit stays unmounted. Do not intercept native ad taps with Compose click handlers or overlays. Configure the MAX Native unit for manual binding.

| Layout need | API |
| --- | --- |
| Containers and spacing | `row`, `column`, `box`, `spacer`, per-side `MaxNativeInsets` |
| Size and placement | `MaxNativeBox`, `MaxNativeSize`, weights, min/max dimensions, fractions, aspect ratios, offsets, main/cross-axis alignment |
| Appearance | Background, border, opacity, corner radius, clipping, stacking and shadow |
| Text and CTA | `MaxNativeTextStyle`, `MaxNativeSlotStyle`, `MaxNativeButtonStyle`, `callToAction` |
| Fonts | `rememberMaxNativeFontFamily` for Compose/resource fonts; native font names, system families or bundled bytes |
| Templates | `MaxNativeTemplates.compact`, `medium`, `feedCard`, with `MaxNativePalette` |
| Offline preview | `MaxNativeLayoutPreview(layout)`, `layout.preview`, `validateMaxNativeAdLayout` |

Use content-sized text (`MaxNativeBox().wrapContentHeight()`) to accommodate accessibility font sizes. iOS Dynamic Type remeasures the bound view. Keep title, CTA, attribution and privacy controls visible; layouts that obscure required targets are rejected. Preview does not request an ad.

The same layout works with a placement, `MaxNativePool` or `MaxNativeLease`. Composition owns leases it acquires; manually acquired leases/pools must be closed by their owner, including a lease that never attaches.

<a id="native-feeds"></a>

## Native feeds and manual preloading

```kotlin
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp

val window = rememberMaxNativeFeedWindow(listState, adSlotsByIndex)
val session = rememberMaxNativeFeed(
    sessionKey = "home-feed",
    placement = articleNative,
    window = window,
    enabled = homeIsVisible,
)
// In each LazyColumn ad item, with the same stable model-owned slot ID:
MaxNativeFeedSlot(session, slotId, nativeLayout, placeholder = {
    androidx.compose.foundation.layout.Spacer(Modifier.height(92.dp))
})
```

Import Compose `height` and `dp` for the placeholder. `adSlotsByIndex` maps current list indexes to stable ad slot IDs; use those same IDs as lazy-list item keys. Keep placement IDs finite and stable, and derive slot IDs from your data model rather than row positions. Reserve placeholder geometry so an unloaded slot can enter the viewport.

The helper derives visible/prefetch/retained ad slots from a LazyColumn/LazyRow. Pass page visibility through `enabled`, even when navigation retains composition. Unkeyed sessions close on disposal; keyed sessions can survive host recreation. Call `MaxAds.nativeFeeds.closeSession("home-feed")` when a keyed destination is permanently discarded.

| Default policy | Value |
| --- | --- |
| Process occupied / speculative inventory | 6 / 4, including reserved requests |
| Concurrent native requests / session capacity | 2 globally / 3 ads per session |
| Lookahead / retained band | Nearest 1 / 1 ad slot along scroll direction |
| Creative lifetime | 1 hour, or earlier MAX expiration |
| Inactive retention | One eligible anchor; same-slot mounted retention enabled |
| Inactive TTL / count | 30 minutes / 32 sessions |
| Live / parked handle limits | 64 / 64 |
| Cross-session unshown reuse | Off; opt in with `MaxAds.nativeFeeds.setReuseUnshownAds(true)` |
| Reuse cache when enabled | At most 2 eligible ads per placement, within budgets, original age below ¾ of lifetime |

Customize `MaxNativePoolPolicy`, `MaxNativeFeedLimits` and `MaxNativeRetentionPolicy`, and share a custom `MaxNativeFeedManager` across feeds that need the same budgets. Parking releases inventory while retaining the handle; reactivation restores its window when capacity allows. Clear, privacy invalidation and memory pressure invalidate inventory and abandoned work. Only never-attached, unshown creatives are eligible for cross-slot reuse. Mounted same-slot retention keeps the same MAX view.

For manual FIFO preload, create `MaxNativePool`, call `preload`, acquire a lease and close it when done. Native requests use two transient-only attempts and a 30-second total deadline per creative by default. Capacity accepts any positive integer; process feed budgets remain separate. `clear()` cancels in-flight and backoff work and permits a new explicit preload.

## App Open

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
// When the host no longer owns this coordinator:
// coordinator.stop()
// controller.close()
```

Create and start it from a coroutine; retain the coordinator/controller in a scope that survives background transitions. The default signal observes the installed Android activity lifecycle or iOS notifications; an overload accepts a custom foreground flow. The host callback must approve each presentation. Cold-start display is opt-in.

Use `setBlocked` during uninterrupted flows. Click suppression defaults to off; `setSkipAfterAdClick(true)` remembers enabled-period clicks for one real foreground return. `returnReports` includes placement, time away and decision. A presentation still settles correctly if the app backgrounds before dismissal. Stop the observer and close its controller when the owner ends.

## Consent and UMP testing

| Mode | Behavior |
| --- | --- |
| `GatherBeforeInitialize` | Updates UMP, presents a form if required, then checks request permission before MAX startup. |
| `InitializeIfAlreadyAllowed` | Updates UMP without a form; initializes only if UMP permits requests. |
| `AppManaged` | Host or configured MAX flow owns consent; direct UMP startup gating is skipped. |

For direct UMP, configure privacy messages against the correct Google application ID. Observe `MaxAds.consent` and `MaxAds.canRequestAds`, and offer `showPrivacyOptions()` when `MaxAds.privacyOptionsAvailable` is true. `canRequestAds` is the admission decision, not a check for an “accept all” button. `MaxPrivacy` should contain only choices the host has actually collected.

**UMP test setup:** from a foreground coroutine, first call `MaxAds.refreshConsent(configuration = MaxConsentConfiguration(), present = false)`. Find UMP's `addTestDeviceHashedId` message in Android Logcat or `UMPDebugSettings.testDeviceIdentifiers` in the Xcode console. Copy its identifier into local configuration; do not hash GAID/IDFA yourself. Emulators/simulators are already UMP test devices. [Google Android testing](https://developers.google.com/admob/android/privacy#testing) · [Google iOS testing](https://developers.google.com/admob/ios/privacy#testing)

Pass the platform-specific hashed ID and host build flag into shared code. Android can supply `BuildConfig.DEBUG`; iOS can choose a Boolean with Swift `#if DEBUG`. The SDK does not supply the example's `isDebug`, identifiers or SDK key:

```kotlin
val consent = MaxConsentConfiguration(
    mode = MaxConsentMode.GatherBeforeInitialize,
    testDeviceHashedIds =
        if (isDebug) listOf(umpTestDeviceHashedId) else emptyList(),
    debugGeography =
        if (isDebug) MaxConsentDebugGeography.Eea
        else MaxConsentDebugGeography.Default,
)
val result = MaxAds.initialize(
    MaxConfiguration(sdkKey = hostSdkKey, consent = consent),
)
```

For simulators, replace the device list with `emptyList()`; for several physical devices, list each UMP identifier. `Eea`, `NotEea` and `RegulatedUsState` simulate supported test regions; `Default` disables the override. Overrides work on test devices and do not replace dashboard messages. Release should use an empty test-device list and `Default`; the SDK does not strip explicit settings automatically.

```kotlin
// Debug-only action, after any active consent form has closed:
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val consentState = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

Run reset/refresh from a foreground coroutine. Reset is development-only, rejects during active forms and does not undo MAX initialization; restart the app process to retest SDK startup. `present = true` shows a form only if required. Check returned errors. Information updates have a 20-second callback bound after the native request starts; active user forms have no deadline. Duplicate form actions return Busy.

**MAX test mode is separate.** `MaxConfiguration.testDeviceAdvertisingIds` takes Android GAID/iOS IDFA before the first MAX initialization. `MaxStartupOptions.requireTestMode = true` gates ads on MAX reporting test mode; it does not turn test mode on or configure UMP. UMP hashed IDs and MAX advertising IDs are different identifiers.

**MAX-managed consent:** choose one form owner. To let MAX handle its startup privacy flow, use an HTTPS policy URL:

```kotlin
MaxAds.initialize(
    MaxConfiguration(
        sdkKey = hostSdkKey,
        consent = MaxConsentConfiguration(mode = MaxConsentMode.AppManaged),
    ),
    MaxStartupOptions(
        managedConsent = MaxManagedConsent(privacyPolicyUrl = privacyPolicyUrl),
    ),
)
```

Do not combine that flow with direct UMP refresh/reset actions. Reset MAX-managed consent by reinstalling the test app. ATT remains an explicit host action through `trackingAuthorization()` / `requestTrackingAuthorization()`; it is not automatically added to direct UMP initialization. For users who qualify as children, skip MAX initialization and use; MAX exposes no child-directed SDK mode.

## Mediation and publisher settings

The consuming app installs the official adapter and network SDK for each enabled ad source, enables it in the MAX dashboard, and provides its app metadata and credentials. Match adapter versions to the pinned native MAX version. This wrapper does not bundle third-party network adapters. Google UMP is a consent SDK, not the Google ad-network adapter.

Use `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `showMediationDebugger()` to inspect installed adapters. `MaxStartupOptions.adUnits` enables selective initialization for the current platform; MAX test mode leaves selective initialization inactive. Initialization hooks provide synchronous (`initializationHooks`) or suspending (`suspendingInitializationHooks`) preparation.

```kotlin
val publisherConfiguration = MaxConfiguration(
    sdkKey = hostSdkKey,
    publisher = MaxPublisherInfo(
        userIdentifier = publisherUserId,
        segments = mapOf(1 to listOf(10, 20)),
    ),
)
// After initialization, from a coroutine:
MaxAds.updateRequestSettings(
    MaxRequestSettings(publisher = MaxPublisherIdUpdate(updatedUserId), muted = true),
)
```

Set segments at initialization. Runtime privacy/publisher-ID changes invalidate wrapper inventory. Pass adapter parameters in `MaxPlacement.networkExtras` / `localExtras`, and per-presentation placement/custom data through `MaxFullScreenShowOptions`. For rewarded server callbacks, configure the endpoint in MAX and supply publisher ID/custom data as appropriate. `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)` encodes Google adapter content mapping.

For iOS, follow the [SPM adapter versions and host setup](#add-mediation-adapters), including the [Google Native container example](#google-mediated-native-ads) when that network serves Native placements.

<a id="revenue-and-diagnostics"></a>

## Revenue, diagnostics and injection

```kotlin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

appScope.launch {
    MaxAds.events.collect { event ->
        when (event) {
            is MaxAdEvent.Paid -> reportRevenue(event.ad, event.value)
            else -> recordAdEvent(event)
        }
    }
}
```

`appScope` and reporting functions belong to the host. Paid events carry the native USD amount, micro-units, precision and MAX response information. An invalid price or empty precision produces no paid event. `addRevenueListener` is an alternative subscription; close it when finished. Native instance IDs correlate load/click/display/paid events. Waterfalls include network status, latency, adapter/SDK versions and errors. Test traffic may omit revenue or server-side reward callbacks.

Observe `MaxAds.loadTelemetry` for attempt IDs, tags, source and terminal outcomes. For developer UI, use `MaxSdkDiagnosticsPanel(manager = …, consentConfiguration = …)`, `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())`, or `MaxDiagnosticsLab`. Pass the same UMP configuration as startup and keep reset/debug actions out of production screens.

On Android, `MaxAdInfo.adReviewCreativeId` comes from MAX's asynchronous Ad Review listener. It remains null before the ID is generated; later event/info snapshots include it when available. Enable the native Ad Review integration in the host to receive these callbacks. Each ID stays associated with its native creative, including callbacks arriving after another ad loads.

Provide a `MaxAdManager` through `LocalMaxAdSource`; `rememberMaxAdManager()` and the Compose ad views use it. `LocalMaxPlacements` supplies placement lookup. `MaxNoOpAds` supports ad-free UI; `LocalMaxAdRenderer` lets a custom backend provide embedded views. The optional `MaxNativeFeedControls` port exposes session, inventory, reuse and memory controls. Missing capabilities are reported as unavailable rather than silently using the MAX singleton.

## Logging

Wrapper logs use the fixed tag **MaxCMP**. Debug output defaults to on and Release output to off:

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
// MaxLogger.enabled = false // Disable all wrapper logs, including custom sinks.
```

`MaxLogger.buildMode = null` selects automatic detection: Android host debuggability or the linked iOS Kotlin/Native binary mode. Set `MaxLogBuildMode.Debug` / `Release` explicitly if the host/framework modes differ. The same gates apply to custom `MaxLogSink` destinations. Native MAX verbose logs are controlled separately by `MaxConfiguration.verboseLogging`.

<a id="run-the-apps"></a>

## Run the included apps

`shared` contains the Compose app; `androidApp` and `iosApp` are its platform hosts. The Native layout preview works without ad credentials.

For Android, append the following settings to the project's root `local.properties`, keeping its existing `sdk.dir` entry. Replace the placeholders with your own values and leave unused formats empty:

```properties
# local.properties: append below the existing sdk.dir entry.
# Values are unquoted. Leave unused settings empty.
MAX_APP_SDK_KEY=YOUR_MAX_SDK_KEY
MAX_APP_BANNER=YOUR_ANDROID_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL=
MAX_APP_REWARDED=
MAX_APP_NATIVE=
MAX_APP_APP_OPEN=
MAX_APP_TEST_DEVICE_IDS=YOUR_ANDROID_GAID
MAX_APP_UMP_APP_ID=
MAX_APP_UMP_TEST_DEVICE_IDS=
```

`MAX_APP_TEST_DEVICE_IDS` accepts comma-separated Android GAIDs. To exercise direct UMP, set `MAX_APP_UMP_APP_ID` to the Google Android application ID (`ca-app-pub-…~…`) and `MAX_APP_UMP_TEST_DEVICE_IDS` to comma-separated UMP hashed test-device IDs. These are different from MAX advertising IDs.

Open Android Studio normally, sync the project and run `androidApp`. The host reads these settings from `local.properties` at build time and generates `BuildConfig` automatically; the UMP Manifest entry uses the same configured application ID. After editing the file, sync and rebuild. `MAX_APP_*` environment variables and `.env` files are not read. Missing settings default to empty strings; an omitted/blank UMP ID leaves direct UMP inactive and uses Google's sample app ID in the Manifest so the host still builds.

For iOS, put the following settings in `iosApp/Local.xcconfig`, which is included by [AdConfiguration.xcconfig](iosApp/AdConfiguration.xcconfig). Replace the placeholders with iOS-specific values and leave unused formats empty:

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL =
MAX_APP_REWARDED =
MAX_APP_NATIVE =
MAX_APP_APP_OPEN =
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_UMP_APP_ID = ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy
MAX_APP_UMP_TEST_DEVICE_IDS = YOUR_UMP_HASHED_TEST_DEVICE_ID
```

MAX test-device IDs use comma-separated iOS IDFAs; UMP uses its own comma-separated hashed identifiers. Set `MAX_APP_UMP_APP_ID` to your real iOS Google application ID for direct UMP or the Google ad network; the host writes it into `GADApplicationIdentifier`. An empty value selects app-managed consent in the included host. Rebuild the app after changing these settings.

Run `androidApp` from Android Studio, or open [MaxCmpApp.xcodeproj](iosApp/MaxCmpApp.xcodeproj) and run scheme `MaxCmp` from Xcode with your signing settings. The hosts require a MAX key and test-device IDs to enable initialization, and require MAX test mode for ad admission. Use your own MAX units; there are no universal MAX test unit IDs. UMP region simulation can be configured in `shared` using the example above.

<a id="max-capabilities"></a>

## MAX capabilities and limits

| Area | Native SDK boundary |
| --- | --- |
| Rewarded introduction | Uses a MAX Rewarded unit; there is no separate rewarded-interstitial native unit. |
| Full-screen inventory | One ready creative per native unit; pools require distinct configured units. |
| iOS Rewarded cancellation | The native per-unit instance/cache is shared and has no force-clear API. Cancelled results stay isolated; a persistent cancelled cache may require a fresh process or different unit. |
| Banner | Fluid/collapsible inventory has no direct MAX equivalent. Expanded/collapsed callbacks describe creative interaction. Same-unit sibling views defer disposal; the wrapper bounds live/retired instances at 16 per unit. |
| Native | MAX owns media/privacy interaction; provider-specific price/store fields, video playback control, swipe-to-click and image-request options have no portable MAX equivalent. |
| Native display events | Derived from MAX's impression-revenue callback; no callback means no wrapper Displayed event. Rendering never synthesizes an impression. |
| Privacy / targeting | Use MAX privacy, publisher ID, segments, adapter extras and selective initialization. Google-only request switches are not exposed as equivalent MAX settings. |
| Audio | MAX mute is supported; ad volume and immersive presentation belong to the presenting SDK/adapter. |

Validate live fills, adapter-specific interactions, delayed rewards, impression/revenue and server callbacks on your deployed Android/iOS devices. Automated wrapper tests do not substitute for network delivery.

## Contributing

Issues and pull requests are welcome. See [Contributing](CONTRIBUTING.md) for source builds, PR checks and maintainer release access, and [AGENTS.md](AGENTS.md) for repository implementation conventions.

## License

[Apache License 2.0](LICENSE).
