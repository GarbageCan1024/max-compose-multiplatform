# 运行仓库内应用

自己的 KMP 项目请从[引入依赖](./installation.md)开始。本页配置仅适用于仓库中的应用，两个平台均使用 JDK 21 运行 Gradle。

直接运行任一应用，点击 **Native layout preview** 即可无凭据预览布局。加载测试广告时，需要填写 MAX SDK Key、MAX 测试设备 ID 和对应格式的广告位 ID。

## Android

在根目录 `local.properties` 中保留 `sdk.dir`，按需添加以下测试配置，值无需引号。在 Android Studio 中同步 Gradle 并运行 `androidApp`。

```properties
MAX_APP_SDK_KEY=YOUR_MAX_SDK_KEY
MAX_APP_TEST_DEVICE_IDS=YOUR_ANDROID_GAID
MAX_APP_BANNER=YOUR_ANDROID_BANNER_AD_UNIT_ID
```

## iOS

将配置写入 `iosApp/Local.xcconfig`。用 Xcode 打开 `iosApp/MaxCmpApp.xcodeproj`，选择 `MaxCmp` 方案，在 iOS 27.3 或更高版本运行。真机运行时请设置签名团队和 Bundle Identifier。

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
```

## 加载测试广告

填写当前平台的 MAX 广告位 ID，未使用的格式留空。多个设备 ID 用英文逗号分隔。UMP 使用独立的哈希设备 ID。

| 可选配置 | 填写内容 |
| --- | --- |
| `MAX_APP_INTERSTITIAL`、`MAX_APP_REWARDED`、`MAX_APP_APP_OPEN` | 对应的插屏、激励或开屏广告位 ID |
| `MAX_APP_NATIVE` | 已配置手动绑定的 Native 广告位 ID |
| `MAX_APP_UMP_APP_ID` | Google 应用 ID（`ca-app-pub-…~…`）。留空时仓库应用选择 `AppManaged`。 |
| `MAX_APP_UMP_TEST_DEVICE_IDS` | [UMP](./consent.md) 输出的哈希设备 ID |

重新构建后点击 **Initialize MAX**。如果未显示该按钮，请检查 `MAX_APP_SDK_KEY` 和 `MAX_APP_TEST_DEVICE_IDS`。仓库应用只在 MAX 确认测试模式时请求广告。点击 **Load diagnostics** 可检查配置和请求。
