# 兼容版本

| MAX CMP | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.5.0 | 1.12.0 | API 26 | 15.0 |

- Kotlin 与 Compose Compiler Gradle 插件使用表中的 Kotlin 版本。SDK 使用 kotlinx.coroutines `1.11.0`。`max-cmp` 需要 Compose Multiplatform。
- 本仓库的 **[Android](./android.md)** 模块使用 JDK 21 构建，Java 和 Kotlin 的编译目标均为 17。
- **[iOS](./ios.md)** 支持 `iosArm64` 和 `iosSimulatorArm64`。按 [Kotlin 兼容指南](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)选择 Xcode，并安装配套的 iOS 平台组件。

## 原生依赖

两个模块均会自动引入下列原生库。请选择支持这些版本的[中介适配器](./mediation.md)。

| 平台 | AppLovin MAX | Google UMP | 引入方式 |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | `max-cmp-core` 通过 Kotlin SwiftPM Import 引入 |

上表的系统最低版本适用于 SDK。宿主应用还需满足所选广告网络的最低系统版本要求。
