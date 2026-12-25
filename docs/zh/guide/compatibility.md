# 兼容版本

<!-- sdk-version-current:start -->

| MAX CMP | Kotlin | Compose Multiplatform | Android 最低版本 | iOS 最低版本 |
| --- | --- | --- | --- | --- |
| 1.0.1 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

- SDK 使用 kotlinx.coroutines `1.11.0`。只有 `max-cmp` 依赖 Compose。Compose Compiler Gradle 插件版本应与 Kotlin 一致。[原生 Android 项目](./android.md#原生-android-项目)可直接使用 Jetpack Compose，无需应用 Compose Multiplatform 插件。
- [Android](./android.md) 的 Java 和 Kotlin 编译目标均为 JVM 17。
- [iOS](./ios.md) 支持 `iosArm64` 和 `iosSimulatorArm64`。按 [Kotlin 兼容指南](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)选择 Xcode，并安装配套的 iOS 平台组件。

## 原生依赖

两个模块均会自动引入下列原生库。请选择支持这些版本的[中介适配器](./mediation.md)，并确保宿主应用满足各广告网络的最低系统版本要求。

| 平台 | AppLovin MAX | Google UMP | 引入方式 |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | `max-cmp-core` 的 Gradle 依赖 |
| iOS | 13.7.0 | 3.1.0 | `max-cmp-core` 通过 Kotlin SwiftPM Import 引入 |
