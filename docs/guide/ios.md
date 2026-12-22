# iOS setup with Swift Package Manager

The SDK pins MAX and UMP in `max-cmp-core`. Kotlin reads those dependencies from Maven metadata and generates a local Swift package for Xcode to link. SwiftPM resolves both libraries without manual package selection in Xcode.

## Link the shared Kotlin framework

Keep an existing direct Xcode integration. If Xcode builds the shared module through the Kotlin CocoaPods plugin, [migrate that module to direct integration](https://kotlinlang.org/docs/multiplatform/multiplatform-cocoapods-spm-migration.html) first. The app can continue using CocoaPods for unrelated native libraries.

Configure the shared module as a static framework.

```kotlin
// shared/build.gradle.kts: inside kotlin { ... }
listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
    target.binaries.framework {
        baseName = "Shared"
        isStatic = true
    }
}
```

In the app target's **Build Phases**, add a Run Script before **Compile Sources**, with **Based on dependency analysis** unchecked.

```sh
set -eu
cd "$SRCROOT/.."
./gradlew :shared:embedAndSignAppleFrameworkForXcode
```

This path assumes the Xcode project is in `iosApp/` next to `shared/`. Adjust it for your layout. Set **User Script Sandboxing** to **No** for this Gradle build phase and make the existing JDK 17 available to Xcode. Do not add a second shared-framework integration if the host already has one. See [Kotlin direct integration](https://kotlinlang.org/docs/multiplatform/multiplatform-direct-integration.html).

Use your framework’s `baseName` in place of `Shared` when importing it from Swift.

## Generate the linkage package once

Install the iOS platform components for your Xcode on macOS. Add the [Maven dependency](./installation.md) and complete direct integration above. Close Xcode and run this from your KMP project root with your own project path and module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Kotlin creates `KotlinMultiplatformLinkedPackage/` next to the `.xcodeproj` and updates the project. Reopen Xcode and check the local package is linked to each app target that uses the SDK. Commit the updated project, the entire generated package and the corresponding `Package.resolved` files. Repeat the command and resolve packages after changing native dependencies.

- Keep Gradle Module Metadata enabled. Both SDK modules inherit the [MAX and UMP versions](./compatibility.md) through [Kotlin SwiftPM Import](https://kotlinlang.org/docs/multiplatform/multiplatform-spm-import.html).
- Link MAX and UMP only once. Use SwiftPM for MAX adapters and avoid duplicate references through CocoaPods or manual frameworks. UMP stays linked when the app manages consent.
- Kotlin/Native tests resolve both packages through Gradle. Run `./gradlew :shared:iosSimulatorArm64Test` with the iOS simulator runtime installed. Initial resolution requires access to the package repositories and their binary downloads.

## Configure the application target

Apply these settings to both Debug and Release, preserving inherited values.

| Xcode setting | Value |
| --- | --- |
| Other Linker Flags | `$(inherited) -ObjC -framework JavaScriptCore` |
| Runpath Search Paths | `$(inherited) @executable_path/Frameworks` |
| Always Embed Swift Standard Libraries | `YES` |
| iOS Deployment Target | Use `15.0` or later and meet the minimum required by your adapters. |

In the app’s `Info.plist`, set `GADApplicationIdentifier` for [Google UMP](https://developers.google.com/admob/ios/privacy). Compose apps also need `CADisableMinimumFrameDurationOnPhone`.

```xml
<key>GADApplicationIdentifier</key>
<string>ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy</string>
<key>CADisableMinimumFrameDurationOnPhone</key>
<true/>
```

Use the **iOS Google application ID** in the format `ca-app-pub-…~…`. Configure the privacy message for that app in Google's Privacy & messaging console. Pass the same ID as `MaxConsentConfiguration.expectedGoogleAppId` in [initialization](./initialization.md). To serve Google ads, add the Google mediation adapter.

If the app presents ATT, provide a localized `NSUserTrackingUsageDescription` explaining its use. ATT is an explicit host action through the SDK, not an automatic side effect of adding a package. Add the [SKAdNetwork IDs](https://support.applovin.com/en/max/ios/overview/skadnetwork), supported orientations and other metadata required by the networks you enable. Select your signing Team and Bundle Identifier for device runs.

Initialize through `MaxAds.initialize` once per process. The default UMP flow completes the required form and checks request permission before starting MAX. Do not also initialize MAX or run a second consent flow in AppDelegate. See [UMP testing](./consent.md) for test geography and hashed device IDs.

## Add mediation adapters

For each selected network, add its **AppLovin MAX adapter package** to the same app target, using **Exact Version** and the adapter Product. SPM brings in that adapter's certified network SDK. These example pins have compatible manifest constraints with MAX **13.7.0** and UMP **3.1.0**.

| Network / SPM repository | Exact Version (SPM tag) | Adapter version | Network SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

In Xcode, enter the encoded SPM tag from the Exact Version column, such as `13120000.0.0` for Google. The pinned manifests for [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google/blob/13120000.0.0/Package.swift), [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds/blob/4220000.0.0/Package.swift) and [Meta](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta/blob/6220100.0.0/Package.swift) each allow MAX `13.0.0..<14.0.0`. Google's network package also allows UMP 3.1.0.

Install only the networks you use. For other networks or versions, consult the [official adapter directory](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager), the adapter's Releases page and its tagged `Package.swift`. Check the MAX version range, certified network SDK, iOS minimum and Xcode requirements before selecting a tag. Pin a release tag.

Enable those networks and configure their credentials and ad units in the MAX dashboard. Complete each network's host settings, including any application IDs, privacy configuration and SKAdNetwork entries. The shared `MaxPlacement` continues to use a **MAX ad unit ID**.

## Google-mediated Native ads

If a Native placement can serve Google ads, install the Google adapter above and add its resolved `GoogleMobileAds` product to the app target for the Swift import below. Supply a fresh Google `NativeAdView` (Objective-C: `GADNativeAdView`) before the first Native preload, on the main thread. Expose the factory through your shared module so the app does not need the SDK’s APIs exported to Swift.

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

Replace `feed_native` with your shared `MaxPlacement.id` and cover every placement that may serve Google Native ads. Return `nil` for other placements and create a new view for each request. The SDK binds the layout's assets inside this container. MAX and the adapter retain responsibility for clicks and impression tracking. [MAX Native integration](https://support.applovin.com/en/max/ios/ad-formats/native-ads)

## Troubleshooting

For a form or full-screen ad, use a single visible key window in a foreground scene. With multiple eligible windows, or while the presenter is being dismissed, the SDK can return `NoHost`. Retry after the intended window is the only active candidate and its transition has finished.

After initialization, use `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `MaxAds.showMediationDebugger()` to check adapter versions and network configuration. Use your MAX ad units in [test mode](./consent.md).

| Symptom | Check |
| --- | --- |
| Undefined AppLovin or UMP symbols in the Xcode app | Rerun `integrateLinkagePackage`, check that the target links `KotlinMultiplatformLinkedPackage` and resolve packages in Xcode. |
| Undefined native symbols only in Kotlin/Native tests | Check Kotlin compatibility, Gradle Module Metadata, SwiftPM resolution logs and Xcode platform components. |
| SPM cannot resolve versions | Check the encoded adapter tag and every native SDK constraint; keep MAX/UMP at the pinned versions instead of changing one dependency independently. |
| UMP reports an app-ID error or no expected form | Check the built app's `GADApplicationIdentifier`, configured privacy message, region and UMP test-device settings. |
