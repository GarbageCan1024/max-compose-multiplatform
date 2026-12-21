# 使用 Swift Package Manager 配置 iOS {#ios-setup}

SDK 在 `max-cmp-core` 声明 MAX 和 UMP 的精确版本。Kotlin 通过 Maven 元数据读取依赖，生成本地 Swift Package 供 Xcode 链接。底层仍使用 SwiftPM，宿主无需逐个搜索、选择版本或添加这两个原生库。

## 链接共享 Kotlin Framework

已经使用 Xcode 直接集成的宿主可以沿用现有配置。若通过 Kotlin CocoaPods 插件将共享模块作为 Pod 构建，需先[将该模块迁移到直接集成](https://kotlinlang.org/docs/multiplatform/multiplatform-cocoapods-spm-migration.html)。宿主中的其他无关原生库仍可使用 CocoaPods。

将共享模块配置为静态 Framework：

```kotlin
// shared/build.gradle.kts: inside kotlin { ... }
listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
    target.binaries.framework {
        baseName = "Shared"
        isStatic = true
    }
}
```

在应用 target 的 **Build Phases** 中添加 Run Script，放在 **Compile Sources** 之前，并取消勾选 **Based on dependency analysis**：

```sh
set -eu
cd "$SRCROOT/.."
./gradlew :shared:embedAndSignAppleFrameworkForXcode
```

上述路径假定 Xcode 工程位于 `iosApp/`，与 `shared/` 同级，请按宿主目录调整。为此 Gradle 构建阶段将 **User Script Sandboxing** 设为 **No**，并确保 Xcode 能使用本机现有的 JDK 17。已有共享 Framework 接入方式时，无需再叠加另一套。详见 [Kotlin 直接集成说明](https://kotlinlang.org/docs/multiplatform/multiplatform-direct-integration.html)。

下文 Swift 示例使用 Framework 名称 `Shared`；实际导入时改为自己的名称。仓库内应用使用 `MaxCmpApp`。

## 首次生成链接包

在 macOS 安装 Xcode 对应的 iOS 平台组件。先按[引入依赖](./installation)添加 Maven 依赖并完成上面的直接集成。关闭 Xcode，在 KMP 根目录运行以下命令，将工程路径和模块名换成自己的。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

1. Kotlin 的任务会修改 `.xcodeproj`，并在旁边创建 `KotlinMultiplatformLinkedPackage/`。重新打开 Xcode，确认应用 target 链接了这个本地包。提交工程变动、生成的整个链接包及相应的 `Package.resolved`。同事和 CI 拉取后可直接构建。仓库自带的应用已完成此步骤。
2. `max-cmp-compose` 和仅使用 `max-cmp-core` 的项目均由 SDK 指定 MAX、UMP 版本，见[兼容版本](./compatibility)。升级 SDK 或更换依赖来源后，重新运行上述任务，解析 Swift Package 并提交更新。保留 Gradle 默认元数据解析，单独复制 klib 或仅解析 POM 会丢失 SwiftPM 依赖信息。
3. 如果之前曾为本 SDK 手动添加 MAX 或 UMP，请移除相应的直接引用。保留其他业务仍需要的引用，核对版本兼容性。MAX 及其适配器统一通过 SwiftPM 管理，避免同时通过 CocoaPods 或手动 XCFramework 重复链接。自管同意流程时也保留 UMP 链接。
4. Kotlin/Native 测试由 Gradle 单独解析和链接依赖，可用 `./gradlew :shared:iosSimulatorArm64Test` 验证。无需为测试创建 Xcode target。首次构建需要能访问两个官方包仓库及其二进制下载地址。

本指南验证了静态 Framework 的直接集成。SwiftPM Import 目前为 Beta。多 target 工程请审查生成的工程差异，确认包只链接到需要它的 target。参考 [Kotlin SwiftPM Import](https://kotlinlang.org/docs/multiplatform/multiplatform-spm-import.html) 和 [Google UMP 配置](https://developers.google.com/admob/ios/privacy)。

## 配置应用 target

Debug 与 Release 均应用以下设置，并保留继承值：

| Xcode 设置 | 值 |
| --- | --- |
| Other Linker Flags | `$(inherited) -ObjC -framework JavaScriptCore` |
| Runpath Search Paths | `$(inherited) @executable_path/Frameworks` |
| Always Embed Swift Standard Libraries | `YES` |
| iOS Deployment Target | SDK 最低支持 `15.0`。若适配器要求更高版本，请按其要求设置。仓库内应用的最低部署版本为 `27.3`。 |

在**应用自身的** Info.plist 中配置 UMP 的 Google 应用 ID 和 Compose 帧时长选项：

```xml
<key>GADApplicationIdentifier</key>
<string>ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy</string>
<key>CADisableMinimumFrameDurationOnPhone</key>
<true/>
```

填写 **iOS Google 应用 ID**（`ca-app-pub-…~…`），不要填写 Google 广告位 ID（`ca-app-pub-…/…`）、MAX SDK Key 或 MAX 广告位。为该 Google 应用在“隐私权和消息”中配置隐私消息，并在[初始化](./initialization)时将同一个 ID 传给 `MaxConsentConfiguration.expectedGoogleAppId`。UMP 与 Google 广告中介适配器用途不同，仅安装 UMP 不会接入 Google 广告。

需要展示 ATT 时，提供说明用途的本地化 `NSUserTrackingUsageDescription`。ATT 由宿主通过 SDK 显式触发，添加 Package 不会自动弹窗。按所启用网络要求补充 [SKAdNetwork ID](https://support.applovin.com/en/max/ios/overview/skadnetwork)、支持方向及其他元数据。真机运行使用自己的签名 Team 与 Bundle Identifier。

统一通过 `MaxAds.initialize` 在进程内初始化一次。默认 UMP 流程会完成所需表单并检查请求许可，再启动 MAX，无需在 AppDelegate 中额外初始化 MAX 或启动第二套同意流程。测试地区和哈希设备 ID 的配置见 [UMP 测试](./consent)。

## 添加中介适配器 {#add-mediation-adapters}

为所选广告网络添加对应的 **AppLovin MAX 适配器 Package**，选择 **Exact Version**，将适配器 Product 加入同一个应用 target。SPM 会引入该适配器认证的广告网络 SDK。以下示例固定版本的清单约束与 MAX **13.7.0**、UMP **3.1.0** 兼容：

| 广告网络／SPM 仓库 | Exact Version（SPM 标签） | 适配器版本 | 广告网络 SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

SPM 使用编码后的标签，与适配器版本号不同：在 Xcode 中输入 `13120000.0.0`，而非 `13.12.0.0`。[Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google/blob/13120000.0.0/Package.swift)、[Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds/blob/4220000.0.0/Package.swift)、[Meta](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta/blob/6220100.0.0/Package.swift) 的固定版本清单均允许 MAX `13.0.0..<14.0.0`，Google 广告网络 Package 也允许 UMP 3.1.0。这些是依赖约束兼容的示例，不代表每个网络都已完成真机广告验收或保证实际填充。

只安装实际使用的网络。其他网络或版本请查阅[官方适配器目录](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager)、适配器 Releases 和对应标签的 `Package.swift`，核对 MAX 版本范围、认证的网络 SDK、iOS 最低版本与 Xcode 要求。选择发布标签，不跟随持续变化的分支。

在 MAX 后台启用这些网络，配置对应凭据和广告位，并完成各网络要求的应用 ID、隐私配置及 SKAdNetwork 条目。安装适配器不能代替后台配置。共享 `MaxPlacement` 仍然填写 **MAX 广告位 ID**。

## Google 中介的 Native 广告 {#google-mediated-native-ads}

Native 广告位可能返回 Google 广告时，安装上述 Google 适配器，并将其解析出的 `GoogleMobileAds` Product 添加到应用 target，供下面的 Swift 代码导入。在主线程、首次 Native 预加载前，配置返回新 Google `NativeAdView`（Objective-C 名称：`GADNativeAdView`）的工厂。通过共享模块暴露工厂入口，无需将封装 SDK 的 API 全部导出给 Swift：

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

将 `feed_native` 换成共享层的 `MaxPlacement.id`，覆盖所有可能返回 Google Native 的广告位。其他广告位返回 nil；每次调用创建新视图，不复用视图实例。封装会在该容器内绑定布局素材，点击与曝光仍由 MAX 和适配器处理。[MAX Native 接入说明](https://support.applovin.com/en/max/ios/ad-formats/native-ads)

## 检查接入结果

分别构建 Apple Silicon 模拟器应用与已签名的 iOS 真机应用。初始化后，通过 `MaxAds.mediatedNetworks()`、`MaxAds.adapterStartup` 和 `MaxAds.showMediationDebugger()` 检查适配器／网络 SDK 版本及网络配置。广告测试使用 MAX 测试模式与自己的 MAX 广告位；本地宿主配置见[运行仓库内应用](./run-apps)。

| 现象 | 检查项 |
| --- | --- |
| Xcode 应用链接时缺少 AppLovin／UMP 符号 | 重新执行 `integrateLinkagePackage`，确认应用 target 链接了 `KotlinMultiplatformLinkedPackage`，并在 Xcode 重新解析包。 |
| 只有 Kotlin/Native 测试缺少原生符号 | 核对 Kotlin 版本、Gradle 模块元数据、SwiftPM 解析日志及 Xcode 平台组件。 |
| SPM 版本解析冲突 | 核对适配器编码标签和所有原生 SDK 约束，保持 MAX／UMP 精确版本，不要单独升级某一项。 |
| UMP 报应用 ID 错误或未出现预期表单 | 检查构建后应用的 `GADApplicationIdentifier`、后台隐私消息、地区和 UMP 测试设备设置。 |

实际填充、Native 交互、收入与奖励回调需按启用网络逐项进行真机验证。Package 解析成功和编译通过不能代替这些验收。
