# MAX Compose Multiplatform

[English](README.md) | [简体中文](README.zh-CN.md)

面向 Android 和 iOS 的 **Kotlin Multiplatform** 项目，在 `commonMain` 中统一处理 AppLovin MAX 的隐私同意、广告加载、展示与收入回调。使用 Compose Multiplatform 可直接展示 Banner 和 Native 广告。

[中文文档站](https://garbagecan1024.github.io/max-compose-multiplatform/zh/) · [接入指南](docs/zh/guide/installation.md) · [兼容版本](docs/zh/guide/compatibility.md)

## 1. 引入 SDK

在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中配置 `google()` 和 `mavenCentral()`，然后在共享模块引入依赖。

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:1.0.0")
    }
}
```

`max-cmp-compose` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目只需在 `commonMain` 引入 `dev.garbage.max.cmp:max-cmp-core:1.0.0`。

**Android R8 混淆**　两个 AAR 均保留原始类名并自带消费规则，Maven 同时提供配套的 Kotlin 源码。宿主开启 R8 时，Gradle 会自动合并规则，无需为 MAX CMP 额外配置。

## 2. 配置宿主

准备 MAX SDK Key，并为各平台使用的每种广告格式创建 MAX 广告位。默认同意流程还需要各平台的 Google 应用 ID，以及在 Google「隐私权和消息」中配置的隐私消息。

- **[Android](docs/zh/guide/android.md)** 在 `Application.onCreate()` 中通过共享模块调用 `installMaxAndroid`。使用 UMP 时，在清单中设置 `com.google.android.gms.ads.APPLICATION_ID`。
- **[iOS](docs/zh/guide/ios.md)** 使用静态 Framework 与 Xcode 直接集成。使用 UMP 时，在应用的 `Info.plist` 中设置 `GADApplicationIdentifier`。首次构建前关闭 Xcode，将下方工程路径和模块名替换为自己的配置，在项目根目录运行以下命令。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

SDK 统一管理 MAX 和 Google UMP 的版本。宿主按启用的广告网络添加[中介适配器](docs/zh/guide/mediation.md)。

## 3. 在 commonMain 展示 Banner

在应用进入前台后，从根组件调用 `AppRoot`。传入 MAX SDK Key、当前平台的 Google 应用 ID 和 `MaxAdUnitIds(android = androidBannerId, ios = iosBannerId)`。只在一个平台投放时，填写对应平台的 ID 即可。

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

每个进程只需初始化一次。默认流程会先更新 UMP 同意信息，按需展示表单，待流程完成并允许请求广告后才启动 MAX。表单关闭前请保持前台宿主可用。`MaxBanner` 会等待请求许可和广告位可见。手动加载的条件见[初始化](docs/zh/guide/initialization.md)，广告位 ID 的选择见[广告位配置](docs/zh/guide/placements.md)。

初始化返回 `Failed(Timeout)` 或 `Failed(NoHost)` 时，按[重试指南](docs/zh/guide/initialization.md)在前台重试。[发布商用户标识](docs/zh/guide/mediation.md)可选，默认为 `null`。使用该标识时，请等待 `MaxAds.updatePublisherId(id)` 返回后再预加载，传入 `null` 即可清除。

## 广告格式与配置

| 广告格式 | 共享 API |
| --- | --- |
| [Banner、MREC 和自适应尺寸](docs/zh/guide/banner.md) | `MaxBanner` |
| [插屏与激励](docs/zh/guide/full-screen.md) | `MaxAds.fullScreen` 搭配 `MaxFormat.Interstitial` 或 `MaxFormat.Rewarded` |
| [多广告位全屏广告池](docs/zh/guide/full-screen.md) | `MaxAds.fullScreenPool`，每次展示可单独传入奖励回调 |
| [带引导页的激励广告](docs/zh/guide/full-screen.md) | `MaxFormat.RewardedInterstitial` 搭配宿主引导页和 MAX 激励广告位 |
| [开屏](docs/zh/guide/app-open.md) | `MaxAppOpenCoordinator` |
| [Native 自定义布局](docs/zh/guide/native-layouts.md)与[信息流](docs/zh/guide/native-feeds.md) | `MaxNativeAd` 和 `rememberMaxNativeFeed` |

激励广告每次调用 `show` 前请记录账号与唯一业务流水号，在本次展示的奖励回调中幂等发奖。收入通过 `MaxAds.addRevenueListener` 在应用级订阅一次，负责上报的协程结束时在 `finally` 中关闭订阅。

[隐私同意、UMP 测试与 ATT](docs/zh/guide/consent.md) · [中介与发布商配置](docs/zh/guide/mediation.md) · [收入与诊断](docs/zh/guide/diagnostics.md) · [日志](docs/zh/guide/logging.md) · [MAX 能力限制](docs/zh/guide/limitations.md)

## 兼容版本

<!-- sdk-version-current:start -->

| MAX CMP | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| 1.0.0 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

Android 使用 JDK 17，JVM 目标版本设为 17。iOS 支持 `iosArm64` 和 `iosSimulatorArm64`。添加广告网络前请核对[工具链与适配器要求](docs/zh/guide/compatibility.md)。

MAX CMP 1.0.0 使用以下原生 SDK。

| 平台 | AppLovin MAX | Google UMP | 引入方式 |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | `max-cmp-core` 通过 Kotlin SwiftPM Import 引入 |

## 参与贡献

[运行仓库内应用](docs/zh/guide/run-apps.md) · [源码构建与提交 PR](CONTRIBUTING.md) · [代码规范](AGENTS.md)

## 许可证

[Apache License 2.0](LICENSE)
