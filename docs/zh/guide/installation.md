# 引入依赖

先核对 [Kotlin、Compose 和平台兼容版本](./compatibility.md)。

准备 MAX SDK Key，并为各平台使用的每种广告格式创建 MAX 广告位。默认同意流程还需要各平台的 Google 应用 ID，以及在 Google「隐私权和消息」中配置的隐私消息。

## 配置 Gradle

在已有的依赖仓库配置中添加以下仓库。

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

在 Android 与 iOS 宿主使用的共享模块中引入 SDK。

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:{{ sdkVersion }}")
    }
}
```

`max-cmp-compose` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目只需在 `commonMain` 引入 `dev.garbage.max.cmp:max-cmp-core:{{ sdkVersion }}`。

**Android 混淆**　SDK 已自带 R8 混淆规则，宿主应用无需为 MAX CMP 额外配置 ProGuard 或 R8 规则。

## 配置宿主应用

- **[Android](./android.md)** 在 `Application.onCreate()` 中通过共享模块调用 `installMaxAndroid`。使用 UMP 时，在清单中设置 `com.google.android.gms.ads.APPLICATION_ID`。
- **[iOS](./ios.md)** 使用静态 Framework 与 Xcode 直接集成。使用 UMP 时，在应用的 `Info.plist` 中设置 `GADApplicationIdentifier`。首次构建前关闭 Xcode，将下方工程路径和模块名替换为自己的配置，在项目根目录运行以下命令。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

重新打开 Xcode，确认应用 target 已链接 `KotlinMultiplatformLinkedPackage`。保留 Gradle 默认的模块元数据解析，以便 Kotlin 获取原生依赖。

SDK 统一管理 MAX 和 Google UMP 的版本。宿主按启用的广告网络添加[中介适配器](./mediation.md)。

## 加载广告

每个进程[初始化](./initialization.md)一次，再[配置广告位](./placements.md)并[展示 Banner](./banner.md)。测试设备与地区的设置见 [MAX 和 UMP 测试](./consent.md)。
