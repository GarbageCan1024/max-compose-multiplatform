# MAX Compose Multiplatform

[English](README.md) | [简体中文](README.zh-CN.md)

面向 Android 与 iOS 的 AppLovin MAX Kotlin Multiplatform／Compose Multiplatform SDK。通过一套 commonMain API 管理同意流程、预加载、原生视图、全屏展示与收入回调。

本 SDK **仅面向 Kotlin Multiplatform 项目**，在共享模块的 `commonMain` 中引入，由 Android 与 iOS 宿主接入该共享模块。独立原生 Android 或 Swift／Objective-C 应用的直接接入不属于本项目支持范围。

[引入依赖](#installation) · [兼容版本](#compatibility) · [iOS／SPM](#ios-setup) · [初始化](#initialization) · [广告格式](#full-screen-ads) · [Native](#native-layouts) · [UMP 测试](#consent-and-ump-testing) · [贡献指南](CONTRIBUTING.md)

<a id="features"></a>

## 功能

| 广告格式 | 共享 API | 渲染／展示方式 |
| --- | --- | --- |
| Banner／MREC／自适应 | `MaxBanner` | Compose 承载 MAX 原生视图 |
| 插屏 | `MaxAds.fullScreen(MaxFormat.Interstitial, …)` | 宿主主动触发全屏展示 |
| 激励 | `MaxAds.fullScreen(MaxFormat.Rewarded, …)` | 奖励事件与展示结果 |
| 激励前导流程 | `MaxFormat.RewardedInterstitial` | 宿主提供可关闭的介绍页，随后展示 MAX Rewarded 广告 |
| App Open | `MaxAppOpenCoordinator` | 宿主批准的前台调度 |
| Native | `MaxNativeAd`、`rememberMaxNativeFeed` | 共享布局 DSL，MAX 负责素材绑定 |

SDK 提供可取消预加载、有限重试、UMP 与隐私选项、显式 iOS ATT 操作、中介诊断、发布商配置及展示级收入。Native 点击、媒体、隐私控件与曝光跟踪由 MAX 原生视图负责。

<a id="installation"></a>

## 引入依赖

在 KMP 工程中配置仓库并添加依赖：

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

`max-cmp-compose` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目，可在 `commonMain` 中改为依赖 `dev.garbage.max.cmp:max-cmp-core:1.0.0`。

需要链接独立 Kotlin/Native 可执行文件（包括 iOS 测试）的共享模块，同时应用同版本 iOS Gradle 插件：

```kotlin
plugins {
    id("dev.garbage.max.cmp.max-cmp-ios") version "1.0.0"
}
```

插件为这些可执行文件提供经过校验的 MAX、UMP Framework；Xcode 应用仍需链接下文列出的 Swift Package。SDK 与插件版本应保持一致。

源码构建环境与 PR 检查见[贡献指南（英文）](CONTRIBUTING.md)。

<a id="compatibility"></a>

## 兼容版本

接入本版本时，使用以下编译器与库版本组合：

<!-- sdk-version-current:start -->

| MAX CMP／iOS Gradle 插件 | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| 1.0.0 | 2.4.20 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

- iOS 制品包含 Kotlin/Native 与 cinterop klib。建议从 Kotlin **2.4.20** 开始接入，不保证与任意 Kotlin 编译器版本兼容。Kotlin 与 Compose Compiler Gradle 插件使用相同版本。`max-cmp-compose` 需要 Compose Multiplatform；`max-cmp-core` 没有 Compose 依赖。
- SDK 使用 coroutines **1.11.0**。Android 使用任意兼容发行商的 JDK **17**，Java／Kotlin 编译目标均设为 **17**。
- iOS 支持 `iosArm64`、`iosSimulatorArm64`。仓库内 Xcode 应用部署目标为 **iOS 18.1**，这是系统最低运行版本，不是 Xcode 版本。请按 [Kotlin 兼容指南](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)选择 Xcode；其中 Kotlin 2.4.20 对应的 Xcode 为 **26.4**。中介适配器可能有额外要求。

MAX CMP 1.0.0 使用的原生 SDK 版本：

| 平台 | AppLovin MAX | Google UMP | 提供方式 |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | 消费方 Xcode 应用链接 Swift Package |

iOS Package 使用表中的精确版本。Maven 制品提供 Kotlin 封装与绑定，原生二进制由应用提供。iOS Gradle 插件为独立 Native 测试提供相同版本，不会为应用安装中介适配器。升级时，将封装、插件与宿主 Package 作为一组核对兼容性。

<a id="android-setup"></a>

## Android 配置

使用 JDK 17，并对齐 Android 应用模块的 Java 与 Kotlin 编译目标：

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

使用 `com.android.kotlin.multiplatform.library` 的共享模块，在 `kotlin { android { … } }` 内设置 `compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }`，该 Android 目标配置同时控制 Kotlin 和已启用的 Java 编译。SDK 制品目标为 JVM 17，不限制 JDK 发行商。

在首个 Activity 恢复前，于 `Application.onCreate` 安装 Android 宿主。在 Manifest 中合并 Application 配置和 Google UMP 应用 ID：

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

使用 UMP 时，将 Google 应用 ID 替换为你的 Android 应用 ID。它与 MAX SDK Key、广告位 ID 不同。SDK 提供 MAX 13.6.4 和 Google UMP 4.0.0，中介适配器需另外安装；按所选网络要求补充广告标识依赖与 Manifest 配置。

<a id="ios-setup"></a>

## 使用 Swift Package Manager 配置 iOS

KMP 项目的共享模块通过 Gradle 引入封装，并将其编入 Kotlin Framework；iOS 宿主链接该 Framework 及下文的 MAX／UMP Swift Package。SPM 提供原生依赖，本 SDK 封装由共享 KMP 模块引入。

### 链接共享 Kotlin Framework

已有共享 Framework 接入配置的宿主继续沿用。通过 Xcode 直接集成时，将共享模块配置为静态 Framework：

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

### 添加 MAX 与 UMP

在 Xcode 选择 **File > Add Package Dependencies…**，依次输入下列仓库 URL，Dependency Rule 选择 **Exact Version**，并将对应 **Product 添加到应用 target**。封装需要这两个原生库，宿主自行管理同意流程时也需要链接 UMP。

| Package | 仓库 URL | Exact Version | Product |
| --- | --- | --- | --- |
| AppLovin MAX | [AppLovin/AppLovin-MAX-Swift-Package](https://github.com/AppLovin/AppLovin-MAX-Swift-Package.git) | `13.7.0` | `AppLovinSDK` |
| Google UMP | [googleads/swift-package-manager-google-user-messaging-platform](https://github.com/googleads/swift-package-manager-google-user-messaging-platform.git) | `3.1.0` | `GoogleUserMessagingPlatform` |

MAX 与所有 MAX 中介适配器统一使用 SPM；移除通过 CocoaPods 或手动 XCFramework 重复安装的对应组件。SPM 会将传递依赖与上述 MAX／UMP 精确版本统一解析，无需再重复安装广告网络 SDK。保留应用的 `Package.resolved`，以便复现选定版本。[MAX SPM 接入说明](https://github.com/AppLovin/AppLovin-MAX-Swift-Package#installation) · [UMP 接入说明](https://developers.google.com/admob/ios/privacy)

### 配置应用 target

Debug 与 Release 均应用以下设置，并保留继承值：

| Xcode 设置 | 值 |
| --- | --- |
| Other Linker Flags | `$(inherited) -ObjC -framework JavaScriptCore` |
| Runpath Search Paths | `$(inherited) @executable_path/Frameworks` |
| Always Embed Swift Standard Libraries | `YES` |
| iOS Deployment Target | 至少 `15.0`；适配器要求更高时按更高值；仓库内应用为 `18.1` |

在**应用自身的** Info.plist 中配置 UMP 的 Google 应用 ID 和 Compose 帧时长选项：

```xml
<key>GADApplicationIdentifier</key>
<string>ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy</string>
<key>CADisableMinimumFrameDurationOnPhone</key>
<true/>
```

填写 **iOS Google 应用 ID**（`ca-app-pub-…~…`），不要填写 Google 广告位 ID（`ca-app-pub-…/…`）、MAX SDK Key 或 MAX 广告位。为该 Google 应用在“隐私权和消息”中配置隐私消息，并在[初始化](#initialization)时将同一个 ID 传给 `MaxConsentConfiguration.expectedGoogleAppId`。UMP 与 Google 广告中介适配器用途不同，仅安装 UMP 不会接入 Google 广告。

需要展示 ATT 时，提供说明用途的本地化 `NSUserTrackingUsageDescription`。ATT 由宿主通过 SDK 显式触发，添加 Package 不会自动弹窗。按所启用网络要求补充 [SKAdNetwork ID](https://support.applovin.com/en/max/ios/overview/skadnetwork)、支持方向及其他元数据。真机运行使用自己的签名 Team 与 Bundle Identifier。

统一通过 `MaxAds.initialize` 在进程内初始化一次。默认 UMP 流程会完成所需表单并检查请求许可，再启动 MAX，无需在 AppDelegate 中额外初始化 MAX 或启动第二套同意流程。测试地区和哈希设备 ID 的配置见 [UMP 测试](#consent-and-ump-testing)。

<a id="add-mediation-adapters"></a>

### 添加中介适配器

为所选广告网络添加对应的 **AppLovin MAX 适配器 Package**，选择 **Exact Version**，将适配器 Product 加入同一个应用 target。SPM 会引入该适配器认证的广告网络 SDK。以下示例固定版本的清单约束与 MAX **13.7.0**、UMP **3.1.0** 兼容：

| 广告网络／SPM 仓库 | Exact Version（SPM 标签） | 适配器版本 | 广告网络 SDK | Product |
| --- | --- | --- | --- | --- |
| [Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google.git) | `13120000.0.0` | 13.12.0.0 | Google Mobile Ads 13.12.0 | `AppLovinMediationGoogleAdapter` |
| [Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds.git) | `4220000.0.0` | 4.22.0.0 | Unity Ads 4.22.0 | `AppLovinMediationUnityAdsAdapter` |
| [Meta Audience Network](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta.git) | `6220100.0.0` | 6.22.1.0 | FBAudienceNetwork 6.22.1 | `AppLovinMediationFacebookAdapter` |

SPM 使用编码后的标签，与适配器版本号不同：在 Xcode 中输入 `13120000.0.0`，而非 `13.12.0.0`。[Google](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Google/blob/13120000.0.0/Package.swift)、[Unity Ads](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-UnityAds/blob/4220000.0.0/Package.swift)、[Meta](https://github.com/AppLovin/AppLovin-MAX-Swift-Package-Meta/blob/6220100.0.0/Package.swift) 的固定版本清单均允许 MAX `13.0.0..<14.0.0`，Google 广告网络 Package 也允许 UMP 3.1.0。这些是依赖约束兼容的示例，不代表每个网络都已完成真机广告验收或保证实际填充。

只安装实际使用的网络。其他网络或版本请查阅[官方适配器目录](https://support.applovin.com/en/max/ios/preparing-mediated-networks#swift-package-manager)、适配器 Releases 和对应标签的 `Package.swift`，核对 MAX 版本范围、认证的网络 SDK、iOS 最低版本与 Xcode 要求。选择发布标签，不跟随持续变化的分支。

在 MAX 后台启用这些网络，配置对应凭据和广告位，并完成各网络要求的应用 ID、隐私配置及 SKAdNetwork 条目。安装适配器不能代替后台配置。共享 `MaxPlacement` 仍然填写 **MAX 广告位 ID**。

<a id="google-mediated-native-ads"></a>

### Google 中介的 Native 广告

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

### 检查接入结果

分别构建 Apple Silicon 模拟器应用与已签名的 iOS 真机应用。初始化后，通过 `MaxAds.mediatedNetworks()`、`MaxAds.adapterStartup` 和 `MaxAds.showMediationDebugger()` 检查适配器／网络 SDK 版本及网络配置。广告测试使用 MAX 测试模式与自己的 MAX 广告位；本地宿主配置见[运行仓库内应用](#run-the-apps)。

| 现象 | 检查项 |
| --- | --- |
| Xcode 应用链接时缺少 AppLovin／UMP 符号 | 必需 Package 的 Product 是否已链接到应用 target；宿主管理同意流程也需要 UMP。 |
| 只有 Kotlin/Native 测试缺少原生符号 | 应用同版本 iOS Gradle 插件；Xcode Package 链接不会为独立测试可执行文件提供依赖。 |
| SPM 版本解析冲突 | 核对适配器编码标签和所有原生 SDK 约束，保持 MAX／UMP 精确版本，不要单独升级某一项。 |
| UMP 报应用 ID 错误或未出现预期表单 | 检查构建后应用的 `GADApplicationIdentifier`、后台隐私消息、地区和 UMP 测试设备设置。 |

实际填充、Native 交互、收入与奖励回调需按启用网络逐项进行真机验证。Package 解析成功和编译通过不能代替这些验收。

<a id="initialization"></a>

## 初始化

从宿主配置创建稳定的配置对象，在前台协程中初始化一次。所有页面共享进程内同一个 MAX 会话：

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

`hostSdkKey`、`hostGoogleAppId` 均由应用提供，`expectedGoogleAppId` 用于校验原生声明。依赖广告的操作应等待 `MaxInitializationState.Ready` 和 `MaxAds.canRequestAds`；Compose 广告视图已经观察请求许可。

默认直接 UMP 流程会更新同意信息、按需展示表单，等待表单完成后检查 UMP 的 `canRequestAds`，再启动 MAX。`startFromStoredConsent` 默认关闭；显式开启后，可在本次信息请求发出后使用有效的已存许可启动。后续撤回导致请求不再获准时，会阻止加载并使缓存失效。初始化本身不会为全部广告位预加载。

非交互原生初始化等待回调最多 40 秒，超时后使用相同配置和启动选项重试，封装会继续等待原始初始化。MAX 托管交互式同意没有该 UI 期限。需保持 Activity／Scene 可用于前台展示。

<a id="placements"></a>

## 广告位

为每个原生格式／平台创建 MAX 广告位，并为逻辑广告位设置稳定 ID：

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

只需填写实际接入平台的广告位 ID，在使用该平台时校验。双端位置参数和具名参数写法均可使用。当前平台缺少 ID 会在原生请求前失败，不会回退到另一端。逻辑 `id` 与可选的 MAX `placement` 字符串、`customData` 分别配置。

<a id="full-screen-ads"></a>

## 全屏广告与预加载

初始化后从协程调用控制器 API。每个格式／广告位保留一个控制器，提前加载，在宿主允许的时机展示：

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

`grantReward` 是宿主奖励发放操作。奖励只选择一条发放路径：`RewardEarned` 也能接收迟到奖励，而 `show()` 返回值可能包含同一奖励，不能两处重复发放。插屏和 App Open 使用各自的 `MaxFormat`；`MaxFormat.RewardedInterstitial` 需由宿主先展示可关闭的介绍页，在用户接受后再调用 show，原生广告使用 MAX Rewarded 广告位。

| 预加载配置 | 行为 |
| --- | --- |
| `attempts = 2` | 首次请求加最多一次网络／内部错误／超时重试，并非缓存两条广告。 |
| `reloadAfterDisplay = true` | 正常关闭后预加载下一条，等待再次显式展示；默认关闭。 |
| 超时 | 默认整个加载序列 30 秒，包含重试和退避。 |
| 重试退避 | 默认首次 2 秒、倍率 2、上限 30 秒；无填充／配置／同意失败直接结束。 |
| `lifetime = null` | 沿用一小时有效期，App Open 为四小时；MAX 可能更早过期。 |
| `cancelPreload()` | 使所拥有库存和已排队请求失效；展示期间调用会阻止补载。 |

通过 `MaxRetryBackoff` 调整退避。尝试次数必须为正，延迟必须有限且为正，最大延迟不小于首次延迟，倍率至少为 1。`LoadFailed` 表示最终结果，每次尝试的失败可从遥测观察。奖励／收入回调默认至少保留原展示所有者 30 秒，不受补载影响。需要多条缓存时，可通过 `MaxAds.fullScreenPool` 组合不同原生广告位。

## Banner

```kotlin
MaxBanner(
    placement = homeBanner,
    size = MaxBannerSize.AnchoredAdaptive,
    visible = homeIsVisible,
    refreshKey = manualRefreshCount,
)
```

支持 `Standard`、`MediumRectangle`、`AnchoredAdaptive`、`InlineAdaptive`。Compose 测量可用宽度并管理视图／控制器生命周期。原生自动刷新仅在宿主活动且 Banner 至少一半可见时运行；导航或遮罩隐藏广告时应设置 `visible = false`。

递增 `refreshKey` 请求手动刷新，UI 刷新会等待在途加载和隐藏阶段。宿主计时刷新可使用 30～120 秒的 `refreshInterval`。`MaxBannerConfiguration` 提供尝试次数、加载总期限、退避和遥测标签。刷新失败保留当前素材，原生视图超时后会在符合条件时退役并替换。控制器 `refresh()` 属于显式预加载，可在隐藏时执行；`enqueueRefresh()` 会等待可见。

KMP 应用的平台视图互操作可使用 `openMaxBannerController`，观察 `views` 替换视图，并在所有者结束时关闭控制器。

<a id="native-layouts"></a>

## Native 布局

内置卡片使用 `MaxNativeAd(placement)`，也可在 `commonMain` 声明布局：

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

保留已挂载视图时，应 remember 同一个布局实例。布局需包含标题、本地化广告标识与隐私选项槽位，每种素材最多声明一次，隐私点击区域至少预留 32 个逻辑单位。提供有界宽度和足够高度；缺少的可选素材会省略，空间不足的布局不会挂载。不要用 Compose 点击处理或遮罩拦截原生广告交互。MAX Native 广告位需配置为手动绑定。

| 布局需求 | API |
| --- | --- |
| 容器与间距 | `row`、`column`、`box`、`spacer`、分边 `MaxNativeInsets` |
| 尺寸与位置 | `MaxNativeBox`、`MaxNativeSize`、权重、最小／最大尺寸、比例、宽高比、偏移、主轴／交叉轴对齐 |
| 外观 | 背景、边框、透明度、圆角、裁剪、层叠与阴影 |
| 文本与 CTA | `MaxNativeTextStyle`、`MaxNativeSlotStyle`、`MaxNativeButtonStyle`、`callToAction` |
| 字体 | `rememberMaxNativeFontFamily` 支持 Compose／资源字体，也可使用原生字体名、系统字体或字体字节 |
| 模板 | `MaxNativeTemplates.compact`、`medium`、`feedCard`，配合 `MaxNativePalette` |
| 离线预览 | `MaxNativeLayoutPreview(layout)`、`layout.preview`、`validateMaxNativeAdLayout` |

文本可使用内容高度（`MaxNativeBox().wrapContentHeight()`）适配辅助功能字号，iOS Dynamic Type 会重新测量已绑定视图。标题、CTA、广告标识与隐私控件需保持可见，遮挡必要目标的布局会被拒绝。预览不会请求广告。

同一布局可用于广告位、`MaxNativePool` 或 `MaxNativeLease`。Composition 管理自己领取的租约；手动领取的租约和素材池由所有者关闭，包括从未成功附着的租约。

<a id="native-feeds"></a>

## Native 信息流与手动预加载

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

占位代码需导入 Compose 的 `height` 与 `dp`。`adSlotsByIndex` 将当前列表索引映射到稳定广告槽位 ID，懒列表键也使用相同 ID。广告位 ID 应有限且稳定，槽位 ID 来自数据模型，不能使用行位置生成。占位组件需保留尺寸，让尚未加载的槽位进入视口。

辅助函数从 LazyColumn／LazyRow 推导可见、预取与保留的广告槽位。即使导航保留了 Composition，也应通过 `enabled` 传入页面可见性。无键会话在退出 Composition 时关闭；带键会话可跨宿主重建保留。带键页面永久丢弃时，调用 `MaxAds.nativeFeeds.closeSession("home-feed")`。

| 默认策略 | 值 |
| --- | --- |
| 进程占用／推测性库存 | 6／4，包含在途预留 |
| Native 并发请求／会话容量 | 全局 2 个／每会话 3 条 |
| 前方预取／后方保留 | 沿滚动方向最近 1／1 个广告槽位 |
| 素材有效期 | 1 小时，或 MAX 更早过期 |
| 停用保留 | 一个合格锚点，默认保留同槽位已挂载视图 |
| 停用 TTL／数量 | 30 分钟／32 个会话 |
| 活动／停放句柄上限 | 64／64 |
| 跨会话未展示素材复用 | 默认关闭，通过 `MaxAds.nativeFeeds.setReuseUnshownAds(true)` 开启 |
| 开启后的复用缓存 | 每广告位最多 2 条，计入预算，原始加载年龄低于有效期的 ¾ |

通过 `MaxNativePoolPolicy`、`MaxNativeFeedLimits`、`MaxNativeRetentionPolicy` 调整策略；需要共享预算的信息流应共用自定义 `MaxNativeFeedManager`。停放释放库存并保留句柄，激活后在容量允许时恢复窗口。清空、隐私失效与内存压力会使库存及放弃的工作失效。跨槽位复用仅接收从未附着、未展示的素材；同槽位挂载保留则复用同一 MAX 视图。

手动 FIFO 预加载可创建 `MaxNativePool`，调用 `preload`、领取租约并在结束时关闭。Native 默认每条素材最多两次瞬时错误尝试，整个序列期限 30 秒。容量可为任意正整数，信息流进程预算独立生效。`clear()` 取消在途和退避工作，之后可显式重新预加载。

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

从协程创建并启动协调器，将协调器／控制器保存在跨前后台切换存活的 Scope 中。默认信号观察已安装的 Android Activity 生命周期或 iOS 通知，也可通过重载传入自定义前台 Flow。每次展示仍需宿主回调批准，冷启动展示需显式开启。

不应打断的流程中调用 `setBlocked`。点击抑制默认关闭，`setSkipAfterAdClick(true)` 将开启期间的点击用于抑制一次真实前台返回。`returnReports` 提供广告位、离开时长和判定结果；关闭前切入后台的展示仍会正确结算。所有者结束时停止观察并关闭控制器。

<a id="consent-and-ump-testing"></a>

## 同意管理与 UMP 测试

| 模式 | 行为 |
| --- | --- |
| `GatherBeforeInitialize` | 更新 UMP，按需展示表单，再检查请求许可并决定是否启动 MAX。 |
| `InitializeIfAlreadyAllowed` | 只更新 UMP、不弹表单，仅在 UMP 允许请求时初始化。 |
| `AppManaged` | 宿主或配置的 MAX 流程负责同意，跳过直接 UMP 启动门禁。 |

直接 UMP 需为正确的 Google 应用 ID 配置隐私消息。观察 `MaxAds.consent`、`MaxAds.canRequestAds`，在 `MaxAds.privacyOptionsAvailable` 为 true 时提供 `showPrivacyOptions()` 入口。`canRequestAds` 是请求准入判断，不是判断是否点击“全部同意”。`MaxPrivacy` 只传入宿主实际收集的选择。

**UMP 测试配置：**先从前台协程调用 `MaxAds.refreshConsent(configuration = MaxConsentConfiguration(), present = false)`。Android 在 Logcat 查找 UMP 的 `addTestDeviceHashedId` 提示，iOS 在 Xcode 控制台查找 `UMPDebugSettings.testDeviceIdentifiers`。将其输出的标识放入本地配置，不要自行对 GAID／IDFA 求哈希。模拟器默认已是 UMP 测试设备。[Google Android 测试说明](https://developers.google.com/admob/android/privacy#testing) · [Google iOS 测试说明](https://developers.google.com/admob/ios/privacy#testing)

宿主向共享代码传入当前平台的哈希 ID 和构建标志，Android 可传入 `BuildConfig.DEBUG`，iOS 可用 Swift `#if DEBUG` 选择布尔值。下例的 `isDebug`、设备标识和 SDK Key 均由应用提供：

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

模拟器可将设备列表替换为 `emptyList()`，多台真机则填入各自 UMP 标识。`Eea`、`NotEea`、`RegulatedUsState` 模拟受支持的测试地区，`Default` 关闭覆盖。地区覆盖只对测试设备生效，不能代替后台消息配置。Release 应使用空测试设备列表与 `Default`；SDK 不会自动移除显式配置。

```kotlin
// Debug-only action, after any active consent form has closed:
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val consentState = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

重置／刷新需从前台协程执行。重置仅用于开发，活动表单期间会拒绝，也不会撤销 MAX 初始化；重测 SDK 启动需重启应用进程。`present = true` 仅在需要时展示表单，并应检查返回错误。信息更新在原生请求发出后最多等回调 20 秒，用户正在操作的表单没有期限，重复表单操作返回 Busy。

**MAX 测试模式单独配置。**首次 MAX 初始化前，通过 `MaxConfiguration.testDeviceAdvertisingIds` 填入 Android GAID／iOS IDFA。`MaxStartupOptions.requireTestMode = true` 要求 MAX 报告测试模式后才放行广告，不会替你开启测试模式或配置 UMP。UMP 哈希 ID 与 MAX 广告标识不是同一标识。

**MAX 托管同意：**表单只选择一个所有者。让 MAX 管理启动隐私流程时，提供 HTTPS 隐私政策地址：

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

不要同时运行直接 UMP 刷新／重置操作。重置 MAX 托管流程需重新安装测试应用。ATT 通过 `trackingAuthorization()`／`requestTrackingAuthorization()` 由宿主显式控制，不会自动插入直接 UMP 初始化。符合儿童条件的用户应跳过全部 MAX 初始化与使用，MAX 不提供 child-directed SDK 模式。

<a id="mediation-and-publisher-settings"></a>

## 中介与发布商配置

消费应用为每个启用的广告源安装官方适配器和网络 SDK，在 MAX 后台启用网络，并配置所需应用元数据与凭据。适配器版本应匹配固定的原生 MAX 版本。本封装不捆绑第三方广告网络适配器；Google UMP 是同意管理 SDK，不是 Google 广告网络适配器。

通过 `MaxAds.mediatedNetworks()`、`MaxAds.adapterStartup` 和 `showMediationDebugger()` 检查已安装适配器。`MaxStartupOptions.adUnits` 支持当前平台选择性初始化，MAX 测试模式下该选择不生效。初始化钩子支持同步准备（`initializationHooks`）和挂起准备（`suspendingInitializationHooks`）。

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

分群在初始化时设置，运行时隐私／发布商 ID 变更会使封装库存失效。适配器参数通过 `MaxPlacement.networkExtras`／`localExtras` 传入，单次展示的 placement／自定义数据通过 `MaxFullScreenShowOptions` 传入。激励服务端回调需在 MAX 配置端点，并按需提供发布商 ID／自定义数据。Google 内容映射可使用 `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`。

iOS 请按 [SPM 适配器版本与宿主配置](#add-mediation-adapters)接入；Native 广告位使用 Google 网络时，还需配置 [Google Native 容器](#google-mediated-native-ads)。

<a id="revenue-and-diagnostics"></a>

## 收入、诊断与注入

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

`appScope` 和上报函数由宿主提供。收入事件包含原生美元金额、微单位金额、精度和 MAX 响应信息，无效价格或空精度不会产生收入事件。也可使用 `addRevenueListener` 订阅，结束时关闭订阅。Native 实例 ID 可关联加载／点击／展示／收入事件，瀑布流包含网络状态、延迟、适配器／SDK 版本与错误。测试流量可能没有收入或服务端奖励回调。

通过 `MaxAds.loadTelemetry` 观察尝试 ID、标签、来源和终态。开发界面可使用 `MaxSdkDiagnosticsPanel(manager = …, consentConfiguration = …)`、`MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` 或 `MaxDiagnosticsLab`，传入与启动相同的 UMP 配置，重置／调试操作不放入生产界面。

Android 的 `MaxAdInfo.adReviewCreativeId` 来自 MAX 的异步 Ad Review 监听回调，ID 生成前为 null，之后的事件／信息快照会在可用时包含该 ID。宿主需启用原生 Ad Review 接入才能收到这些回调。ID 按原生素材关联，下一条广告加载后的迟到回调也不会串到新素材。

通过 `LocalMaxAdSource` 提供 `MaxAdManager`，`rememberMaxAdManager()` 与 Compose 广告视图会使用该管理器。`LocalMaxPlacements` 提供广告位查询，`MaxNoOpAds` 支持无广告界面，`LocalMaxAdRenderer` 可为自定义后端提供嵌入视图。可选的 `MaxNativeFeedControls` 提供会话、库存、复用和内存控制，缺少的能力会报告不可用，不会暗中调用 MAX 单例。

<a id="logging"></a>

## 日志

封装日志使用固定 TAG **MaxCMP**，默认开启 Debug 输出、关闭 Release 输出：

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
// MaxLogger.enabled = false // Disable all wrapper logs, including custom sinks.
```

`MaxLogger.buildMode = null` 自动读取 Android 宿主可调试标志或 iOS 链接的 Kotlin/Native 二进制模式。宿主／Framework 模式不一致时，可显式设置 `MaxLogBuildMode.Debug`／`Release`。自定义 `MaxLogSink` 同样受这些开关约束。MAX 原生详细日志通过 `MaxConfiguration.verboseLogging` 单独控制。

<a id="run-the-apps"></a>

## 运行仓库内应用

`shared` 是共享 Compose 应用，`androidApp`、`iosApp` 是双端宿主。Native 布局预览不需要广告凭据。

Android 在项目根目录的 `local.properties` 中追加以下配置，保留文件已有的 `sdk.dir`。将占位值替换为自己的参数，不使用的广告格式留空：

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

`MAX_APP_TEST_DEVICE_IDS` 填写 Android GAID，多台设备用逗号分隔。测试直接 UMP 时，`MAX_APP_UMP_APP_ID` 填写 Google Android 应用 ID（`ca-app-pub-…~…`），`MAX_APP_UMP_TEST_DEVICE_IDS` 填写逗号分隔的 UMP 测试设备哈希 ID，它与 MAX 广告标识不同。属性值不加引号。

正常打开 Android Studio，Sync 后运行 `androidApp` 即可。宿主在构建时读取 `local.properties` 并自动生成 `BuildConfig`，UMP Manifest 也使用同一配置的应用 ID。修改文件后重新 Sync 和构建，无需从终端启动 AS。宿主不再读取 `MAX_APP_*` 环境变量或 `.env` 文件。缺少的配置默认为空字符串；UMP ID 未填写或为空时不启用直接 UMP，Manifest 使用 Google 示例应用 ID，宿主仍可编译。

iOS 在 `iosApp/Local.xcconfig` 中填写以下配置，由 [AdConfiguration.xcconfig](iosApp/AdConfiguration.xcconfig) 引入。将占位值换成 iOS 对应值，未使用的广告格式留空：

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

MAX 测试设备填写逗号分隔的 iOS IDFA；UMP 填写其自身提供的、逗号分隔的哈希标识。使用直接 UMP 或 Google 广告网络时，`MAX_APP_UMP_APP_ID` 填写真实 iOS Google 应用 ID，宿主会将其写入 `GADApplicationIdentifier`。留空时，仓库内宿主选择应用自行管理同意的模式。修改配置后重新构建应用。

Android Studio 运行 `androidApp`；Xcode 打开 [MaxCmpApp.xcodeproj](iosApp/MaxCmpApp.xcodeproj)，选择 `MaxCmp` scheme，配置自己的签名后运行。宿主需要 MAX Key 与测试设备 ID 才开放初始化，且要求 MAX 测试模式才放行广告。使用自己创建的 MAX 广告位，MAX 没有通用测试广告位 ID。需要模拟 UMP 地区时，可在 `shared` 按上文示例配置。

<a id="max-capabilities"></a>

## MAX 能力与限制

| 范围 | 原生 SDK 边界 |
| --- | --- |
| 激励前导流程 | 使用 MAX Rewarded 广告位，没有独立的原生 rewarded-interstitial 广告位。 |
| 全屏库存 | 每个原生广告位一条就绪素材，多缓存池需使用不同已配置广告位。 |
| iOS Rewarded 取消 | 原生实例／缓存按广告位共享，没有强制清空 API。取消结果保持隔离，持续重放的取消缓存可能需要新进程或不同广告位恢复。 |
| Banner | Fluid／collapsible 库存没有直接对应；展开／收起回调表示素材交互。同单元兄弟视图需延迟统一销毁，封装限制活动加退役实例最多 16 个。 |
| Native | 媒体／隐私交互由 MAX 管理，特定来源的价格／商店字段、视频播放控制、滑动点击和图片请求选项没有通用 MAX 对应。 |
| Native 展示事件 | 来自 MAX 展示级收入回调，没有回调便没有封装 Displayed 事件；渲染不会自行合成曝光。 |
| 隐私／定向 | 使用 MAX 隐私、发布商 ID、分群、适配器参数与选择性初始化，不把 Google 专属请求开关当作 MAX 等价设置。 |
| 音频 | 支持 MAX 静音，广告音量与沉浸式展示由展示 SDK／适配器负责。 |

在实际部署的 Android／iOS 设备上验收填充、适配器交互、迟到奖励、曝光／收入及服务端回调。封装自动化测试不能代替广告网络真实投放。

<a id="contributing"></a>

## 参与贡献

欢迎提交 Issue 与 PR。源码构建、PR 检查和维护者发布权限见[贡献指南（英文）](CONTRIBUTING.md)，代码协作约定见 [AGENTS.md](AGENTS.md)。

<a id="license"></a>

## 许可证

使用 [Apache License 2.0](LICENSE)。
