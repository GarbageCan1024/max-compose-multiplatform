# MAX Compose Multiplatform

[English](README.md) | [简体中文](README.zh-CN.md)

面向 Android 与 iOS 的 AppLovin MAX Kotlin Multiplatform／Compose Multiplatform SDK。通过一套 commonMain API 管理同意流程、预加载、原生视图、全屏展示与收入回调。

本 SDK **仅面向 Kotlin Multiplatform 项目**，在共享模块的 `commonMain` 中引入，由 Android 与 iOS 宿主接入该共享模块。独立原生 Android 或 Swift／Objective-C 应用的直接接入不属于本项目支持范围。

[完整文档](https://garbagecan1024.github.io/max-compose-multiplatform/zh/) · [Android 配置](docs/zh/guide/android.md) · [iOS／SPM](docs/zh/guide/ios.md) · [UMP 测试](docs/zh/guide/consent.md)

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

插件为这些可执行文件提供经过校验的 MAX、UMP Framework；Xcode 应用仍需链接 [iOS 接入指南](docs/zh/guide/ios.md)中的 Swift Package。SDK 与插件版本应保持一致。

源码构建环境与 PR 检查见[贡献指南（英文）](CONTRIBUTING.md)。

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

## 快速开始

先完成 [Android](docs/zh/guide/android.md) 与 [iOS／SPM](docs/zh/guide/ios.md)宿主配置，再从共享代码的前台协程中初始化，每个进程只初始化一次：

```kotlin
import dev.garbage.max.cmp.*

MaxAds.initialize(
    MaxConfiguration(
        sdkKey = hostSdkKey,
        consent = MaxConsentConfiguration(
            mode = MaxConsentMode.GatherBeforeInitialize,
            expectedGoogleAppId = hostGoogleAppId,
        ),
    ),
)
```

MAX SDK Key 与当前平台 Google 应用 ID 由宿主提供。默认 UMP 流程先完成所需表单并检查许可，再启动 MAX。加载广告前等待 `MaxInitializationState.Ready` 和 `MaxAds.canRequestAds`，详见[初始化与所有权](docs/zh/guide/initialization.md)。

## 使用指南

- [广告位与单平台 ID](docs/zh/guide/placements.md)
- [全屏广告与预加载](docs/zh/guide/full-screen.md)
- [Banner 与刷新](docs/zh/guide/banner.md)
- [自定义 Native 布局](docs/zh/guide/native-layouts.md)
- [Native 信息流与手动预加载](docs/zh/guide/native-feeds.md)
- [App Open 调度](docs/zh/guide/app-open.md)
- [同意管理、UMP 测试与 ATT](docs/zh/guide/consent.md)
- [中介与发布商配置](docs/zh/guide/mediation.md)
- [收入、诊断与注入](docs/zh/guide/diagnostics.md)
- [日志](docs/zh/guide/logging.md)
- [运行仓库内应用](docs/zh/guide/run-apps.md)
- [MAX 能力与真机验收](docs/zh/guide/limitations.md)

## 参与贡献

欢迎提交 Issue 与 PR。源码构建、PR 检查和维护者发布权限见[贡献指南（英文）](CONTRIBUTING.md)，代码协作约定见 [AGENTS.md](AGENTS.md)。

## 许可证

使用 [Apache License 2.0](LICENSE)。
