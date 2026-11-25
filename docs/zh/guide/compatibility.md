# 兼容版本 {#compatibility}

接入本版本时，使用以下编译器与库版本组合：

| MAX CMP／iOS Gradle 插件 | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.4.20 | 1.12.0 | API 26 | 15.0 |

- iOS 制品包含 Kotlin/Native 与 cinterop klib。建议从 Kotlin **2.4.20** 开始接入，不保证与任意 Kotlin 编译器版本兼容。Kotlin 与 Compose Compiler Gradle 插件使用相同版本。`max-cmp-compose` 需要 Compose Multiplatform；`max-cmp-core` 没有 Compose 依赖。
- SDK 使用 coroutines **1.11.0**。Android 使用任意兼容发行商的 JDK **17**，Java／Kotlin 编译目标均设为 **17**。
- iOS 支持 `iosArm64`、`iosSimulatorArm64`。仓库内 Xcode 应用部署目标为 **iOS 18.1**，这是系统最低运行版本，不是 Xcode 版本。请按 [Kotlin 兼容指南](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)选择 Xcode；其中 Kotlin 2.4.20 对应的 Xcode 为 **26.4**。中介适配器可能有额外要求。

MAX CMP {{ sdkVersion }} 使用的原生 SDK 版本：

| 平台 | AppLovin MAX | Google UMP | 提供方式 |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | 消费方 Xcode 应用链接 Swift Package |

iOS Package 使用表中的精确版本。Maven 制品提供 Kotlin 封装与绑定，原生二进制由应用提供。iOS Gradle 插件为独立 Native 测试提供相同版本，不会为应用安装中介适配器。升级时，将封装、插件与宿主 Package 作为一组核对兼容性。
