# 兼容版本 {#compatibility}

接入本版本时，使用以下编译器与库版本组合：

| MAX CMP | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.5.0 | 1.12.0 | API 26 | 15.0 |

- iOS 制品包含 Kotlin/Native 和 cinterop klib。建议使用表中的 Kotlin 版本，并让 Kotlin 和 Compose Compiler Gradle 插件版本保持一致。`max-cmp-compose` 依赖 Compose Multiplatform，`max-cmp-core` 可单独使用。
- SDK 使用 coroutines **1.11.0**。Android 使用任意兼容发行商的 JDK **17**，Java／Kotlin 编译目标均设为 **17**。
- iOS 支持 `iosArm64` 和 `iosSimulatorArm64`。仓库内应用的最低部署版本为 **iOS 27.3**。中介适配器可能有额外要求。
- [Kotlin 兼容指南](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)中与上表 Kotlin 版本对应的是 Xcode **27.0**。仓库内应用已使用 Xcode **27.3** 构建，并在 **iOS 27.3** 模拟器上启动验证。

MAX CMP {{ sdkVersion }} 使用的原生 SDK 版本：

| 平台 | AppLovin MAX | Google UMP | 提供方式 |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | `max-cmp-core` 通过 Kotlin SwiftPM Import 传递 |

iOS 原生依赖通过 Gradle 模块元数据传递。请保留 Gradle 默认的元数据解析方式。此版本的 Kotlin 将 [SwiftPM Import](https://kotlinlang.org/docs/whatsnew25.html#swiftpm-import-is-now-in-beta) 标记为 Beta。
