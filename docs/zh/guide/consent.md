# 同意管理与 UMP 测试

使用 Google UMP 时，请为 [Android 清单](./android.md)或 [iOS Info.plist](./ios.md) 中声明的 Google 应用 ID 配置隐私消息。[初始化](./initialization.md)时通过 `MaxConsentConfiguration.mode` 选择一种流程。

| 模式 | 行为 |
| --- | --- |
| `GatherBeforeInitialize`（默认） | 更新 UMP，按需展示表单。UMP 允许请求广告后再启动 MAX。 |
| `InitializeIfAlreadyAllowed` | 只更新 UMP，不展示表单。已有请求许可时才启动 MAX。 |
| `AppManaged` | 宿主在初始化前自行处理同意，或使用 [MAX 托管流程](#由-max-管理同意流程)。SDK 跳过直接调用 UMP 的检查。 |

`MaxStartupOptions.startFromStoredConsent` 默认为 `false`，会等待本次 UMP 更新。开启后，UMP 更新开始时可使用仍有效的历史许可提前启动 MAX。对于儿童用户，请跳过 MAX 初始化和广告请求。

通过 `MaxAds.consent` 观察 UMP 状态。当 `MaxAds.privacyOptionsAvailable.value` 为 `true` 时，提供隐私设置入口。用户点击后，在前台协程中调用 `MaxAds.showPrivacyOptions()`。表单关闭前请保持展示宿主可用。打开隐私表单会暂停请求并清空广告缓存，请等 `MaxAds.canRequestAds.value` 恢复为 `true` 后重新加载。

## 测试 UMP 表单

1. 在真机的前台协程中调用 `MaxAds.refreshConsent(present = false)`。从 [Android Logcat](https://developers.google.com/admob/android/privacy#testing) 的 `addTestDeviceHashedId` 或 [Xcode 控制台](https://developers.google.com/admob/ios/privacy#testing) 的 `UMPDebugSettings.testDeviceIdentifiers` 日志中复制 UMP 输出的哈希 ID。
2. 将 ID 放入 `umpTestDeviceHashedIds: List<String>`，模拟器传空列表即可。由宿主提供 `isDebug`，Android 可使用 `BuildConfig.DEBUG`，iOS 可使用 Swift `#if DEBUG`。
3. 将下面的 `consent` 传给 `MaxConfiguration`。测试设备可用 `Eea`、`NotEea` 或 `RegulatedUsState` 模拟地区。表单是否展示还取决于后台配置的隐私消息。

```kotlin
val consent = MaxConsentConfiguration(
    expectedGoogleAppId = googleAppId,
    testDeviceHashedIds = if (isDebug) umpTestDeviceHashedIds else emptyList(),
    debugGeography = if (isDebug) MaxConsentDebugGeography.Eea
                     else MaxConsentDebugGeography.Default,
)
```

要在测试设备上重复查看表单，等当前表单关闭后，在前台协程中执行以下代码。检查 `state.error` 和 `state.canRequestAds`。如需重新测试 MAX 启动流程，请重启应用进程。

```kotlin
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val state = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

## 测试 MAX 广告

准备自己的 MAX SDK Key 和 MAX 广告位 ID。`maxTestDeviceIds: List<String>` 填写 Android GAID 或 iOS IDFA。UMP 哈希 ID 仅用于 UMP 测试。用下面的调用替换[常规初始化](./initialization.md)，其中 `consent` 沿用上面的配置。

```kotlin
val result = MaxAds.initialize(
    MaxConfiguration(
        sdkKey = sdkKey,
        consent = consent,
        testDeviceAdvertisingIds = if (isDebug) maxTestDeviceIds else emptyList(),
    ),
    MaxStartupOptions(requireTestMode = isDebug),
)
```

`requireTestMode = true` 只在 MAX 确认测试模式后放行请求，单独设置它无法开启测试模式。如果初始化返回 `Ready` 但 `testModeEnabled` 为 `false`，请检查设备 ID 和 MAX 测试设置后重启应用。正式环境请将两个设备列表设为空，地区设为 `Default`，并使用 `requireTestMode = false`。

## 由 MAX 管理同意流程

选择 `AppManaged` 并提供 HTTPS 隐私政策地址。此配置替代直接调用 UMP 的流程，请勿再调用 UMP 刷新和重置接口。

```kotlin
MaxAds.initialize(
    MaxConfiguration(
        sdkKey = sdkKey,
        consent = MaxConsentConfiguration(mode = MaxConsentMode.AppManaged),
    ),
    MaxStartupOptions(
        managedConsent = MaxManagedConsent(privacyPolicyUrl = privacyPolicyUrl),
    ),
)
```

仅在测试构建中使用 `forceGdprForTesting`。需要重置 MAX 托管的同意流程时，请重新安装测试应用。

## iOS 跟踪授权

[配置用途说明](./ios.md)后，通过 `MaxAds.trackingAuthorization()` 查询授权状态。如需申请 ATT，请在前台调用 `MaxAds.requestTrackingAuthorization()`。直接调用 UMP 的流程不会自动申请 ATT。

全屏广告、隐私表单和 ATT 提示同一时间只能展示一个。发生冲突时，表单或广告可能返回 `Busy`，ATT 请求可能返回当前授权状态。请等当前界面关闭后再试。
