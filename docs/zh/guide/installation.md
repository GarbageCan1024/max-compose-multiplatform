# 引入依赖

先核对 [Kotlin、Compose 和平台兼容版本](./compatibility.md)。没有 Key 时可以[离线预览 Native 布局](./native-layouts.md)。加载广告（含测试广告）需要 MAX SDK Key，并为各平台使用的广告格式创建 [MAX 广告位](./placements.md)。

## 配置 Gradle

在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中添加 `google()` 和 `mavenCentral()`，然后在共享模块中选择一项依赖。

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("io.github.garbagecan1024:max-cmp:{{ sdkVersion }}")
    }
}
```

`max-cmp` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目只需在 `commonMain` 引入 `io.github.garbagecan1024:max-cmp-core:{{ sdkVersion }}`。

两个模块均提供源码和离线 API 文档。解压对应模块的 `-javadoc.jar`，打开 `index.html` 即可查阅共享、Android 和 iOS API。

两种接入方式均自动引入 MAX 和 Google UMP。宿主按实际启用的广告网络添加[中介适配器](./mediation.md)。

## 配置宿主应用

使用默认 UMP 流程时，请为各平台的 Google 应用配置隐私消息，并填写对应的 Google 应用 ID。

- [Android](./android.md) 在 `Application.onCreate()` 中调用 `installMaxAndroid`，在应用清单中填写 Google 应用 ID。SDK 自带 R8 消费规则。
- [iOS](./ios.md) 将共享模块以静态 Framework 直接集成到 Xcode，在 `Info.plist` 中设置 `GADApplicationIdentifier`。首次构建前关闭 Xcode，按实际工程路径和模块名运行下方命令。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

重新打开 Xcode，确认应用 target 已链接 `KotlinMultiplatformLinkedPackage`。

## 加载广告

在[初始化 MAX](./initialization.md) 之前配置[测试设备](./consent.md)，然后用 [Banner](./banner.md) 测试首个广告位。
