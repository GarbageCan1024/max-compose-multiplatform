# 运行仓库内应用 {#run-the-apps}

`shared` 是共享 Compose 应用，`androidApp`、`iosApp` 是双端宿主。Native 布局预览不需要广告凭据。

Android 在项目根目录的 `local.properties` 中追加以下配置，保留文件已有的 `sdk.dir`。将占位值替换为自己的参数，不使用的广告格式留空：

```properties
# local.properties: append below the existing sdk.dir entry.
# Values are unquoted. Leave unused settings empty.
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

`MAX_APP_TEST_DEVICE_IDS` 填写 Android GAID，多台设备用逗号分隔。测试直接 UMP 时，`MAX_APP_UMP_APP_ID` 填写 Google Android 应用 ID（`ca-app-pub-…~…`），`MAX_APP_UMP_TEST_DEVICE_IDS` 填写逗号分隔的 UMP 测试设备哈希 ID，它与 MAX 广告标识不同。属性值不加引号。

正常打开 Android Studio，Sync 后运行 `androidApp` 即可。宿主在构建时读取 `local.properties` 并自动生成 `BuildConfig`，UMP Manifest 也使用同一配置的应用 ID。修改文件后重新 Sync 和构建，无需从终端启动 AS。宿主不再读取 `MAX_APP_*` 环境变量或 `.env` 文件。缺少的配置默认为空字符串；UMP ID 未填写或为空时不启用直接 UMP，Manifest 使用 Google 示例应用 ID，宿主仍可编译。

iOS 在 `iosApp/Local.xcconfig` 中填写以下配置，由 [AdConfiguration.xcconfig](https://github.com/GarbageCan1024/max-compose-multiplatform/blob/master/iosApp/AdConfiguration.xcconfig) 引入。将占位值换成 iOS 对应值，未使用的广告格式留空：

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL =
MAX_APP_REWARDED =
MAX_APP_NATIVE =
MAX_APP_APP_OPEN =
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_UMP_APP_ID = ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy
MAX_APP_UMP_TEST_DEVICE_IDS = YOUR_UMP_HASHED_TEST_DEVICE_ID
```

MAX 测试设备填写逗号分隔的 iOS IDFA；UMP 填写其自身提供的、逗号分隔的哈希标识。使用直接 UMP 或 Google 广告网络时，`MAX_APP_UMP_APP_ID` 填写真实 iOS Google 应用 ID，宿主会将其写入 `GADApplicationIdentifier`。留空时，仓库内宿主选择应用自行管理同意的模式。修改配置后重新构建应用。

Android Studio 运行 `androidApp`；Xcode 打开 [MaxCmpApp.xcodeproj](https://github.com/GarbageCan1024/max-compose-multiplatform/tree/master/iosApp/MaxCmpApp.xcodeproj)，选择 `MaxCmp` scheme，配置自己的签名后运行。宿主需要 MAX Key 与测试设备 ID 才开放初始化，且要求 MAX 测试模式才放行广告。使用自己创建的 MAX 广告位，MAX 没有通用测试广告位 ID。需要模拟 UMP 地区时，可在 `shared` 按 [UMP 测试示例](./consent)配置。
