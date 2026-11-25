# iOS setup with Swift Package Manager {#ios-setup}

In a KMP project, the shared module consumes the wrapper through Gradle and includes it in its Kotlin framework. The iOS host links that framework and the MAX/UMP Swift packages below. SPM supplies the native dependencies; the wrapper itself is consumed through the shared KMP module.

## Link the shared Kotlin framework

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

## Add MAX and UMP

In Xcode, choose **File > Add Package Dependencies…**, enter each repository URL below, select **Exact Version**, and add its **Product to the application target**. Both native libraries are required by the wrapper, including when the host manages consent itself.

| Package | Repository URL | Exact Version | Product |
| --- | --- | --- | --- |
| AppLovin MAX | [AppLovin/AppLovin-MAX-Swift-Package](https://github.com/AppLovin/AppLovin-MAX-Swift-Package.git) | `13.7.0` | `AppLovinSDK` |
| Google UMP | [googleads/swift-package-manager-google-user-messaging-platform](https://github.com/googleads/swift-package-manager-google-user-messaging-platform.git) | `3.1.0` | `GoogleUserMessagingPlatform` |

Keep MAX and all MAX adapters under SPM. Remove duplicate installations of those components through CocoaPods or manual XCFrameworks. SPM can share transitive dependencies with the explicit MAX/UMP pins above; do not add another copy of a network SDK. Keep the app's `Package.resolved` to reproduce the selected versions. [MAX SPM setup](https://github.com/AppLovin/AppLovin-MAX-Swift-Package#installation) · [UMP setup](https://developers.google.com/admob/ios/privacy)

## Configure the application target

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

Use the **iOS Google application ID** (`ca-app-pub-…~…`), not a Google ad unit ID (`ca-app-pub-…/…`), MAX SDK key or MAX unit. Configure the privacy message for that app in Google's Privacy & messaging console. Pass the same ID as `MaxConsentConfiguration.expectedGoogleAppId` in [initialization](./initialization). UMP is separate from the Google mediation adapter; installing UMP alone does not enable Google ads.

If the app presents ATT, provide a localized `NSUserTrackingUsageDescription` explaining its use. ATT is an explicit host action through the SDK, not an automatic side effect of adding a package. Add the [SKAdNetwork IDs](https://support.applovin.com/en/max/ios/overview/skadnetwork), supported orientations and other metadata required by the networks you enable. Select your signing Team and Bundle Identifier for device runs.

Initialize through `MaxAds.initialize` once per process. The default UMP flow completes the required form and checks request permission before starting MAX. Do not also initialize MAX or run a second consent flow in AppDelegate. See [UMP testing](./consent) for test geography and hashed device IDs.

## Add mediation adapters {#add-mediation-adapters}

For each selected network, add its **AppLovin MAX adapter package** to the same app target, using **Exact Version** and the adapter Product. SPM brings in that adapter's certified network SDK. These example pins have compatible manifest constraints with MAX **13.7.0** and UMP **3.1.0**:

| Network / SPM repository | Exact Version (SPM tag) | Adapter version | Network SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

The encoded SPM tag is different from the adapter version: enter `13120000.0.0`, not `13.12.0.0`, in Xcode. The pinned manifests for [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google/blob/13120000.0.0/Package.swift), [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds/blob/4220000.0.0/Package.swift) and [Meta](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta/blob/6220100.0.0/Package.swift) each allow MAX `13.0.0..<14.0.0`. Google's network package also allows UMP 3.1.0. These are dependency-compatibility examples, not a guarantee of live fill or device validation for every network.

Install only the networks you use. For other networks or versions, consult the [official adapter directory](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager), the adapter's Releases page and its tagged `Package.swift`. Check the MAX version range, certified network SDK, iOS minimum and Xcode requirements before selecting a tag. Use release tags rather than a moving branch.

Enable those networks and configure their credentials and ad units in the MAX dashboard. Complete each network's host settings, including any application IDs, privacy configuration and SKAdNetwork entries. Adapter installation alone does not complete dashboard setup. The shared `MaxPlacement` continues to use a **MAX ad unit ID**.

## Google-mediated Native ads {#google-mediated-native-ads}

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

## Check the integration

Build for an Apple Silicon simulator and a signed iOS device. After initialization, inspect `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `MaxAds.showMediationDebugger()` to check installed adapter/SDK versions and network configuration. Use MAX test mode and your own MAX units for ad tests; follow [Run the included apps](./run-apps) for local host settings.

| Symptom | Check |
| --- | --- |
| Undefined AppLovin or UMP symbols in the Xcode app | Required package Products are linked to the app target, including UMP when consent is app-managed. |
| Undefined native symbols only in Kotlin/Native tests | Apply the matching iOS Gradle plugin; Xcode package linkage does not supply a standalone test executable. |
| SPM cannot resolve versions | Check the encoded adapter tag and every native SDK constraint; keep MAX/UMP at the pinned versions instead of changing one dependency independently. |
| UMP reports an app-ID error or no expected form | Check the built app's `GADApplicationIdentifier`, configured privacy message, region and UMP test-device settings. |

Verify live delivery, Native interactions, revenue and rewarded callbacks on physical devices for every enabled network. Package resolution and a successful build alone do not validate those callbacks.
