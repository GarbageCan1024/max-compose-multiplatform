# MAX Compose Multiplatform

[![Maven Central · max-cmp](https://img.shields.io/maven-central/v/io.github.garbagecan1024/max-cmp?strategy=releaseProperty&label=Maven%20Central&color=006D77)](https://central.sonatype.com/artifact/io.github.garbagecan1024/max-cmp)
[![Apache License 2.0](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
[![Verify](https://github.com/GarbageCan1024/max-compose-multiplatform/actions/workflows/verify.yml/badge.svg?branch=master)](https://github.com/GarbageCan1024/max-compose-multiplatform/actions/workflows/verify.yml)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white)](#兼容版本)

[English](README.md) | [简体中文](README.zh-CN.md)

面向 Android 和 iOS 的 **Kotlin Multiplatform** 项目，在 `commonMain` 中统一处理 AppLovin MAX 的隐私同意、广告加载、展示与收入回调。使用 Compose Multiplatform 可直接展示 Banner 和 Native 广告。

[中文文档站](https://garbagecan1024.github.io/max-compose-multiplatform/zh/) · [API 参考](https://garbagecan1024.github.io/max-compose-multiplatform/api/) · [接入指南](docs/zh/guide/installation.md) · [兼容版本](docs/zh/guide/compatibility.md)

## 1. 引入 SDK

在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中配置 `google()` 和 `mavenCentral()`，然后在共享模块引入依赖。

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:1.0.1")
    }
}
```

`max-cmp` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目只需在 `commonMain` 引入 `io.github.garbagecan1024:max-cmp-core:1.0.1`。

## 2. 配置宿主

两个模块均自动引入 AppLovin MAX 和 Google UMP。按启用的广告网络添加[中介适配器](docs/zh/guide/mediation.md)。使用默认 UMP 流程时，请为各平台的 Google 应用配置隐私消息。

- [Android](docs/zh/guide/android.md) 在 `shared/src/androidMain` 中封装调用 `installMaxAndroid(application)` 的函数，再从 `Application.onCreate()` 调用该函数。在清单中设置 `com.google.android.gms.ads.APPLICATION_ID`。AAR 自带 R8 消费规则，宿主无需为 MAX CMP 额外配置混淆规则。
- [iOS](docs/zh/guide/ios.md) 将共享模块以静态 Framework 直接集成到 Xcode，在 `Info.plist` 中设置 `GADApplicationIdentifier`。Kotlin 通过生成的 Swift 包链接 MAX 和 UMP。首次构建前关闭 Xcode，按实际路径和模块名运行下方命令。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

## 3. 在 commonMain 展示 Banner

应用进入前台后，在导航容器外层调用 `AppRoot`。加载[测试广告](docs/zh/guide/consent.md#测试-max-广告)前，请在初始化时配置测试设备。没有 MAX SDK Key 时，可先[离线预览 Native 布局](docs/zh/guide/native-layouts.md#离线预览)。

| 参数 | 传入值 |
| --- | --- |
| `sdkKey` | AppLovin MAX SDK Key。 |
| `googleAppId` | 当前平台清单或 `Info.plist` 中配置的 Google 应用 ID。 |
| `bannerIds` | [MAX Banner 广告位 ID](docs/zh/guide/placements.md)。双端使用 `MaxAdUnitIds(androidBannerId, iosBannerId)`，单端只需传入 `android = androidBannerId` 或 `ios = iosBannerId`。 |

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

UMP 允许请求广告后，MAX 在每个进程中[初始化](docs/zh/guide/initialization.md)一次。SDK 就绪且广告位可见时，`MaxBanner` 自动加载广告。

## 原生 Android 项目

使用 Kotlin 的原生 Android 应用，直接在 `app/build.gradle.kts` 的 `dependencies` 中引入第 1 步的一个依赖即可。无需 KMP 插件、`shared` 模块或 iOS 配置。

- **Jetpack Compose** — 选择 `max-cmp`，可使用 `MaxBanner` 和 `MaxNativeAd`。上例的广告位参数只需传 `MaxAdUnitIds(android = bannerId)`。
- **XML/View** — 选择 `max-cmp-core`，无需 Compose 即可使用全屏广告和 `openMaxBannerController`。展示 Native 广告可参考 [XML 中的 Native 广告](docs/zh/guide/android.md#xml-中的-native-广告)。

在 `Application.onCreate()` 中直接调用 `installMaxAndroid(this)`。清单配置、前台初始化和视图释放请见[原生 Android 接入指南](docs/zh/guide/android.md#原生-android-项目)。

## 广告格式与配置

| 广告格式 | 共享 API |
| --- | --- |
| [Banner、MREC 和自适应尺寸](docs/zh/guide/banner.md) | `MaxBanner` |
| [插屏与激励](docs/zh/guide/full-screen.md) | `MaxAds.fullScreen` 搭配 `MaxFormat.Interstitial` 或 `MaxFormat.Rewarded` |
| [多广告位全屏广告池](docs/zh/guide/full-screen.md) | `MaxAds.fullScreenPool`，每次展示可单独传入奖励回调 |
| [带引导页的激励广告](docs/zh/guide/full-screen.md) | `MaxFormat.RewardedInterstitial` 搭配宿主引导页和 MAX 激励广告位 |
| [开屏](docs/zh/guide/app-open.md) | `MaxAppOpenCoordinator` |
| [Native 自定义布局](docs/zh/guide/native-layouts.md)与[信息流](docs/zh/guide/native-feeds.md) | `MaxNativeAd` 和 `rememberMaxNativeFeed` |

[隐私同意、UMP 测试与 ATT](docs/zh/guide/consent.md) · [中介与发布商配置](docs/zh/guide/mediation.md) · [收入与诊断](docs/zh/guide/diagnostics.md) · [日志](docs/zh/guide/logging.md) · [MAX 能力限制](docs/zh/guide/limitations.md)

## 兼容版本

<!-- sdk-version-current:start -->

| MAX CMP | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| 1.0.1 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

Android 编译目标为 JVM 17。iOS 支持 `iosArm64` 和 `iosSimulatorArm64`。添加广告网络前请核对[工具链与适配器要求](docs/zh/guide/compatibility.md)。

MAX CMP 1.0.1 使用以下原生 SDK。

| 平台 | AppLovin MAX | Google UMP | 引入方式 |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | `max-cmp-core` 通过 Kotlin SwiftPM Import 引入 |

## 参与贡献

[运行仓库内应用](docs/zh/guide/run-apps.md) · [源码构建与提交 PR](CONTRIBUTING.md) · [代码规范](AGENTS.md)

## 特别致谢

特别感谢 [Meet Miyani](https://github.com/Meet-Miyani) 创建并开源 [AdMob CMP](https://github.com/Meet-Miyani/admob-compose-multiplatform)。
受该项目的设计启发，我们在 `commonMain` 中提供统一的 Kotlin API 来加载和展示广告，将平台相关的操作交给 Android 和 iOS 各自的 MAX 原生 SDK 处理。

## 许可证

MAX Compose Multiplatform 使用 [Apache License 2.0](LICENSE)。
AppLovin MAX、Google UMP 和可选的中介 SDK 分别适用各自的条款，详见 [NOTICE](NOTICE)。
