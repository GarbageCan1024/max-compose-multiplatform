# 同意管理与 UMP 测试

| 模式 | 行为 |
| --- | --- |
| `GatherBeforeInitialize`（默认） | 更新 UMP，按需展示表单，再检查请求许可并决定是否启动 MAX。 |
| `InitializeIfAlreadyAllowed` | 只更新 UMP、不弹表单，仅在 UMP 允许请求时初始化。 |
| `AppManaged` | 宿主或配置的 MAX 流程负责同意，跳过 SDK 直接调用 UMP 的流程。 |

使用 UMP 时，请为 [Android 清单](./android.md)或 [iOS Info.plist](./ios.md) 中的 Google 应用 ID 配置隐私消息。观察 `MaxAds.consent` 和 `MaxAds.canRequestAds`。请求许可取决于适用地区和表单选择，`MaxPrivacy` 只传入宿主实际收集的选择。

当 `MaxAds.privacyOptionsAvailable.value` 为 `true` 时，提供隐私设置入口。用户点击后，从前台协程调用 `MaxAds.showPrivacyOptions()`。

对于符合儿童条件的用户，请跳过 MAX 初始化和广告请求。MAX 不提供面向儿童的 SDK 模式。

## 测试 UMP 表单

获取真机测试标识时，在前台协程中调用 `MaxAds.refreshConsent(configuration = MaxConsentConfiguration(), present = false)`。Android 在 Logcat 查找 UMP 的 `addTestDeviceHashedId` 提示，iOS 在 Xcode 控制台查找 `UMPDebugSettings.testDeviceIdentifiers`。将其输出的标识放入本地配置，不要自行对 GAID／IDFA 求哈希。模拟器默认已是 UMP 测试设备。[Google Android 测试说明](https://developers.google.com/admob/android/privacy#testing) · [Google iOS 测试说明](https://developers.google.com/admob/ios/privacy#testing)

宿主向共享代码传入当前平台的哈希 ID 和构建标志，Android 可传入 `BuildConfig.DEBUG`，iOS 可用 Swift `#if DEBUG` 选择布尔值。下例的 `isDebug`、设备标识和 SDK Key 均由应用提供。

```kotlin
val consent = MaxConsentConfiguration(
    mode = MaxConsentMode.GatherBeforeInitialize,
    testDeviceHashedIds =
        if (isDebug) listOf(umpTestDeviceHashedId) else emptyList(),
    debugGeography =
        if (isDebug) MaxConsentDebugGeography.Eea
        else MaxConsentDebugGeography.Default,
)
val result = MaxAds.initialize(
    MaxConfiguration(sdkKey = hostSdkKey, consent = consent),
)
```

模拟器可将设备列表替换为 `emptyList()`，多台真机则填入各自 UMP 标识。`Eea`、`NotEea`、`RegulatedUsState` 模拟受支持的测试地区，`Default` 关闭覆盖。地区覆盖只对测试设备生效，不能代替后台消息配置。Release 应使用空测试设备列表与 `Default`；SDK 不会自动移除显式配置。

```kotlin
// Debug only, after the current form closes
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val consentState = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

等当前表单关闭后，在前台协程中重置。重新测试 MAX 启动流程时请重启应用进程。`present = true` 只在需要时展示表单，请检查返回状态中的错误。信息更新的超时时间为 20 秒。用户操作表单没有时限，重复请求会返回 `Busy`。

## 测试 MAX 广告

首次初始化前，通过 `MaxConfiguration.testDeviceAdvertisingIds` 传入 Android GAID 或 iOS IDFA。UMP 使用自己输出的哈希标识。需要限制为测试流量时，传入 `MaxStartupOptions(requireTestMode = true)`。该选项只在 MAX 报告测试模式时放行请求，单独设置它无法开启测试模式。

## 由 MAX 管理同意流程

选择 `AppManaged`，提供 HTTPS 隐私政策地址，并让 MAX 统一管理启动表单。此模式下不要同时调用直接 UMP 刷新或重置接口。

```kotlin
MaxAds.initialize(
    MaxConfiguration(
        sdkKey = hostSdkKey,
        consent = MaxConsentConfiguration(mode = MaxConsentMode.AppManaged),
    ),
    MaxStartupOptions(
        managedConsent = MaxManagedConsent(privacyPolicyUrl = privacyPolicyUrl),
    ),
)
```

需要重置 MAX 托管的同意流程时，重新安装测试应用。

## iOS 跟踪授权

在 [iOS 宿主中配置用途说明](./ios.md)后，可通过 `MaxAds.trackingAuthorization()` 查询授权状态，并按需调用 `MaxAds.requestTrackingAuthorization()`。直接 UMP 流程不会自动请求 ATT。
