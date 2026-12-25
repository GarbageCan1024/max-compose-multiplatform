# 引入依赖

先核对 [Kotlin、Compose 和平台兼容版本](./compatibility.md)。示例中的 KMP 共享模块名为 `shared`，请替换为自己的模块名和工程路径。

仅开发原生 Android 应用时，直接查看 [Jetpack Compose 或 XML/View 接入说明](./android.md#原生-android-项目)。

## 配置 Gradle

在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中添加 `google()` 和 `mavenCentral()`。使用 Compose Multiplatform 时，在 `commonMain` 引入以下依赖。

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:{{ sdkVersion }}")
    }
}
```

`max-cmp` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目只需引入 `io.github.garbagecan1024:max-cmp-core:{{ sdkVersion }}`。

两种接入方式均自动引入 MAX 和 Google UMP。宿主按实际启用的广告网络添加[中介适配器](./mediation.md)。

## 配置宿主应用

使用默认 [UMP 流程](./consent.md)时，请为各平台的 Google 应用配置隐私消息，并在对应平台填写 Google 应用 ID。

- [Android](./android.md) 在 `Application.onCreate()` 中通过 `androidMain` 的函数调用 `installMaxAndroid`，在清单中设置 `com.google.android.gms.ads.APPLICATION_ID`。
- [iOS](./ios.md) 将共享模块以静态 Framework 直接集成到 Xcode，在 `Info.plist` 中设置 `GADApplicationIdentifier`。首次构建 iOS 应用前关闭 Xcode，在项目根目录执行下方命令。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

重新打开 Xcode，确认应用 target 已链接 `KotlinMultiplatformLinkedPackage`。

## 加载广告

没有 Key 时可以[离线预览 Native 布局](./native-layouts.md)。加载测试广告前，先配置[测试设备](./consent.md)，用 MAX SDK Key [初始化 MAX](./initialization.md)，再用当前平台和广告格式对应的 MAX 广告位 ID 创建[广告位](./placements.md)。Compose 项目可先展示 [Banner](./banner.md)，两个模块都可以展示[插屏广告](./full-screen.md)。
