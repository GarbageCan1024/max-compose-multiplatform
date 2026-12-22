# 兼容版本

| MAX CMP | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.5.0 | 1.12.0 | API 26 | 15.0 |

- Kotlin 与 Compose Compiler Gradle 插件使用表中的 Kotlin 版本。SDK 使用 kotlinx.coroutines `1.11.0`。`max-cmp-compose` 需要 Compose Multiplatform。
- **[Android](./android.md)** 使用 JDK 17，Java 和 Kotlin 的编译目标均设为 17。
- **[iOS](./ios.md)** 支持 `iosArm64` 和 `iosSimulatorArm64`。按 [Kotlin 兼容指南](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)选择 Xcode，并安装配套的 iOS 平台组件。

## 原生依赖

MAX CMP {{ sdkVersion }} 使用以下原生 SDK。

| 平台 | AppLovin MAX | Google UMP | 引入方式 |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | `max-cmp-core` 通过 Kotlin SwiftPM Import 引入 |

Kotlin SwiftPM Import 依赖 Gradle 模块元数据，请保留默认解析配置。选择[中介适配器](./mediation.md)时，核对其支持的 MAX 版本范围和系统要求。应用的最低系统版本须同时满足 SDK 和所选网络的要求。
