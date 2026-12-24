# 配置 iOS 宿主

在共享模块[引入依赖](./installation.md)后，保留 Gradle 默认的模块元数据解析。Kotlin SwiftPM Import 会通过生成的本地包链接 [MAX 和 Google UMP](./compatibility.md)，无需在 Xcode 单独添加这两个 SDK。

## 链接共享 Kotlin Framework

将共享模块配置为静态 Framework，并[直接集成到 Xcode](https://kotlinlang.org/docs/multiplatform/multiplatform-direct-integration.html)。若共享模块使用 Kotlin CocoaPods 插件，请先[迁移该模块](https://kotlinlang.org/docs/multiplatform/multiplatform-cocoapods-spm-migration.html)。其他原生库仍可使用 CocoaPods。

```kotlin
// shared/build.gradle.kts: inside kotlin { ... }
listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
    target.binaries.framework {
        baseName = "Shared"
        isStatic = true
    }
}
```

已直接集成的项目可沿用现有构建脚本。首次配置时，在应用 target 的 **Build Phases** 中添加 **Run Script**，放在 **Compile Sources** 之前。取消勾选 **Based on dependency analysis**，将 **User Script Sandboxing** 设为 **No**。

```sh
set -eu
cd "$SRCROOT/.."
./gradlew :shared:embedAndSignAppleFrameworkForXcode
```

示例假设 `iosApp/` 与 `shared/` 同级。请按项目实际情况调整路径和模块名，并确保 Xcode 能使用项目所需的 JDK 运行 Gradle。

## 首次生成链接包

关闭 Xcode，将命令中的路径替换为实际的 `.xcodeproj` 路径，在 KMP 项目根目录执行下方命令。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

重新打开 Xcode，确认使用 SDK 的应用 target 已链接 `KotlinMultiplatformLinkedPackage`。将 `.xcodeproj`、同目录下生成的完整链接包及对应的 `Package.resolved` 一起提交。原生依赖变化后重新执行此步骤。

## 配置应用 target

Debug 和 Release 均使用以下设置。

| Xcode 设置 | 值 |
| --- | --- |
| Other Linker Flags | `$(inherited) -ObjC -framework JavaScriptCore` |
| Runpath Search Paths | `$(inherited) @executable_path/Frameworks` |
| Always Embed Swift Standard Libraries | `YES` |
| iOS Deployment Target | SDK 最低支持 `15.0`。若适配器要求更高版本，请按其要求设置。 |

使用默认 UMP 流程时，在应用的 `Info.plist` 中填写 **iOS Google 应用 ID**。使用 Compose 时还需设置 `CADisableMinimumFrameDurationOnPhone`。

```xml
<key>GADApplicationIdentifier</key>
<string>ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy</string>
<key>CADisableMinimumFrameDurationOnPhone</key>
<true/>
```

在 [commonMain 中初始化 MAX](./initialization.md) 一次即可。如果设置了 `MaxConsentConfiguration.expectedGoogleAppId`，请传入与 `Info.plist` 中一致的 Google 应用 ID。

使用 [ATT](./consent.md) 时提供本地化的 `NSUserTrackingUsageDescription`。根据所选网络的要求补充 [SKAdNetwork ID](https://support.applovin.com/en/max/ios/overview/skadnetwork) 等元数据。

## 添加中介适配器

按[启用的广告网络](./mediation.md)，在 Xcode 的 **File → Add Package Dependencies** 中添加对应的适配器仓库。选择 **Exact Version**，填写第二列的 SwiftPM 标签，将表中的 Product 链接到应用 target。SwiftPM 会自动引入对应的广告网络 SDK。

| 广告网络／SPM 仓库 | Exact Version（SPM 标签） | 适配器版本 | 广告网络 SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

其他版本请查阅[官方适配器目录](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager)及对应标签的 `Package.swift`，核对 MAX、广告网络 SDK、系统最低版本与 Xcode 要求。

## Google 中介的 Native 广告

如果 Native 广告位可能返回 Google 广告，还需将 Google Mobile Ads 包中的 `GoogleMobileAds` Product 链接到应用 target。首次 Native 预加载前，在主线程注册视图工厂。将示例中的 `Shared` 替换为 Framework 的 `baseName`。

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

将 `feed_native` 换成相应的 `MaxPlacement.id`。每次请求都要创建新的 `NativeAdView`，其他广告位返回 `nil`。详见 [MAX Native 接入说明](https://support.applovin.com/en/max/ios/ad-formats/native-ads)。

## 常见问题

| 现象 | 检查项 |
| --- | --- |
| 链接时缺少 MAX 或 UMP 符号 | 重新运行 `integrateLinkagePackage`，检查应用 target 并在 Xcode 重新解析包。 |
| SwiftPM 版本冲突 | 核对适配器标签和[原生 SDK 版本](./compatibility.md)。 |
| `NoHost` | 等待前台只有一个可用的主窗口且转场结束后重试。 |
| UMP 应用 ID 错误或未出现预期表单 | 检查应用的 `GADApplicationIdentifier`、隐私消息及 [UMP 测试配置](./consent.md)。 |
