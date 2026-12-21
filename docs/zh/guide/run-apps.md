# 运行仓库内应用

本页配置只用于运行仓库自带的应用。要在自己的 KMP 项目中使用 SDK，请从[引入依赖](./installation.md)开始。

运行任一宿主后，点击 **Native layout preview** 即可预览布局，无需 SDK Key。要加载广告，请按平台填写下方配置并重新构建。

## Android

使用 JDK 17 和版本目录指定的 Android SDK。在根目录的 `local.properties` 中保留 `sdk.dir`，追加以下配置，值无需引号。在 Android Studio 中同步 Gradle，运行 `androidApp`。

```properties
MAX_APP_SDK_KEY=YOUR_MAX_SDK_KEY
MAX_APP_BANNER=YOUR_ANDROID_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL=
MAX_APP_REWARDED=
MAX_APP_NATIVE=
MAX_APP_APP_OPEN=
MAX_APP_TEST_DEVICE_IDS=YOUR_ANDROID_GAID
MAX_APP_UMP_APP_ID=
MAX_APP_UMP_TEST_DEVICE_IDS=
```

## iOS

仓库内 iOS 应用的最低部署版本为 **iOS 27.3**。在 Xcode 中安装相应的 iOS 平台组件，选择兼容的模拟器或真机。将以下配置写入 `iosApp/Local.xcconfig`，打开 `iosApp/MaxCmpApp.xcodeproj`，运行 `MaxCmp` 方案。真机运行时请设置签名团队和 Bundle Identifier。

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL =
MAX_APP_REWARDED =
MAX_APP_NATIVE =
MAX_APP_APP_OPEN =
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_UMP_APP_ID =
MAX_APP_UMP_TEST_DEVICE_IDS =
```

## 加载测试广告

1. 填写 `MAX_APP_SDK_KEY` 和 `MAX_APP_TEST_DEVICE_IDS`。Android 填 GAID，iOS 填 IDFA，多台设备用英文逗号分隔。
2. 按需填写当前平台的 MAX 广告位 ID。未使用的广告格式留空。
3. 使用 UMP 时，将 `MAX_APP_UMP_APP_ID` 设为当前平台的 Google 应用 ID（`ca-app-pub-…~…`）。进行 [UMP 测试](./consent.md)时，将 UMP 输出的哈希设备 ID 填入 `MAX_APP_UMP_TEST_DEVICE_IDS`，多个值用英文逗号分隔。仓库宿主在应用 ID 留空时使用 `AppManaged`。
4. 重新构建后点击 **Initialize MAX**，确认 MAX 已报告测试模式。仓库宿主只在测试模式下请求广告。加载失败时可通过 **Networks** 和 **Load diagnostics** 查看原因。
