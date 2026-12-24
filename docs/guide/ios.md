# iOS setup

[Add the SDK](./installation.md) to the shared module and keep Gradle Module Metadata enabled. Kotlin SwiftPM Import supplies [MAX and Google UMP](./compatibility.md) through a generated local package. There is no need to add either SDK separately in Xcode.

## Link the shared Kotlin framework

Use [direct Xcode integration](https://kotlinlang.org/docs/multiplatform/multiplatform-direct-integration.html) with a static framework. If you use the Kotlin CocoaPods plugin for the shared module, [migrate that module](https://kotlinlang.org/docs/multiplatform/multiplatform-cocoapods-spm-migration.html) first. Other native libraries can still use CocoaPods.

```kotlin
// shared/build.gradle.kts: inside kotlin { ... }
listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
    target.binaries.framework {
        baseName = "Shared"
        isStatic = true
    }
}
```

If the app already embeds the framework directly, keep its existing build phase. Otherwise add a **Run Script** before **Compile Sources** in the app target’s **Build Phases**. Uncheck **Based on dependency analysis** and set **User Script Sandboxing** to **No**.

```sh
set -eu
cd "$SRCROOT/.."
./gradlew :shared:embedAndSignAppleFrameworkForXcode
```

This example assumes `iosApp/` and `shared/` are siblings. Adjust the paths and module name to match your project. Ensure Xcode can run Gradle with your project’s JDK.

## Generate the linkage package once

Close Xcode and run this command from the KMP project root with your `.xcodeproj` path.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Reopen Xcode and confirm that each app target using the SDK links `KotlinMultiplatformLinkedPackage`. Keep the generated package next to the `.xcodeproj` and commit both with the corresponding `Package.resolved` files. Regenerate the package when native dependencies change.

## Configure the application target

Apply these settings to Debug and Release.

| Xcode setting | Value |
| --- | --- |
| Other Linker Flags | `$(inherited) -ObjC -framework JavaScriptCore` |
| Runpath Search Paths | `$(inherited) @executable_path/Frameworks` |
| Always Embed Swift Standard Libraries | `YES` |
| iOS Deployment Target | Use `15.0` or later and meet the minimum required by your adapters. |

For the default UMP flow, set your iOS **Google application ID** in `Info.plist`. Compose apps also need the frame duration setting.

```xml
<key>GADApplicationIdentifier</key>
<string>ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy</string>
<key>CADisableMinimumFrameDurationOnPhone</key>
<true/>
```

[Initialize MAX in commonMain](./initialization.md) only once. If you set `MaxConsentConfiguration.expectedGoogleAppId`, use the same Google app ID as in `Info.plist`.

For [ATT](./consent.md), add a localized `NSUserTrackingUsageDescription`. Include the [SKAdNetwork IDs](https://support.applovin.com/en/max/ios/overview/skadnetwork) and other metadata required by the networks you enable.

## Add mediation adapters

For each [enabled network](./mediation.md), add the adapter repository in Xcode under **File → Add Package Dependencies**. Select **Exact Version**, enter the SwiftPM tag in the second column and link the listed product to the app target. SwiftPM resolves the network SDK.

| Network / SPM repository | Exact Version (SPM tag) | Adapter version | Network SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

For other versions, check the [adapter directory](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager) and the tagged `Package.swift` for MAX, network SDK, deployment target and Xcode requirements.

## Google-mediated Native ads

If Google can serve a Native placement, also link the `GoogleMobileAds` product from the Google Mobile Ads package to the app target. Register a factory on the main thread before the first Native preload. Replace `Shared` with your framework’s `baseName`.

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

Replace `feed_native` with each eligible `MaxPlacement.id`. Return a fresh `NativeAdView` for each request and `nil` for other placements. See [MAX Native integration](https://support.applovin.com/en/max/ios/ad-formats/native-ads).

## Troubleshooting

| Symptom | Check |
| --- | --- |
| Missing MAX or UMP symbols | Rerun `integrateLinkagePackage`, check the app target and resolve packages in Xcode. |
| SwiftPM version conflict | Check the adapter tag against the [native SDK versions](./compatibility.md). |
| `NoHost` | Wait for a single foreground key window and for any presentation transition to finish. |
| UMP app ID error or missing form | Check the app’s `GADApplicationIdentifier`, privacy message and [UMP test settings](./consent.md). |
