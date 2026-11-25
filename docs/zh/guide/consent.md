# 同意管理与 UMP 测试 {#consent-and-ump-testing}

| 模式 | 行为 |
| --- | --- |
| `GatherBeforeInitialize` | 更新 UMP，按需展示表单，再检查请求许可并决定是否启动 MAX。 |
| `InitializeIfAlreadyAllowed` | 只更新 UMP、不弹表单，仅在 UMP 允许请求时初始化。 |
| `AppManaged` | 宿主或配置的 MAX 流程负责同意，跳过直接 UMP 启动门禁。 |

直接 UMP 需为正确的 Google 应用 ID 配置隐私消息。观察 `MaxAds.consent`、`MaxAds.canRequestAds`，在 `MaxAds.privacyOptionsAvailable` 为 true 时提供 `showPrivacyOptions()` 入口。`canRequestAds` 是请求准入判断，不是判断是否点击“全部同意”。`MaxPrivacy` 只传入宿主实际收集的选择。

**UMP 测试配置：**先从前台协程调用 `MaxAds.refreshConsent(configuration = MaxConsentConfiguration(), present = false)`。Android 在 Logcat 查找 UMP 的 `addTestDeviceHashedId` 提示，iOS 在 Xcode 控制台查找 `UMPDebugSettings.testDeviceIdentifiers`。将其输出的标识放入本地配置，不要自行对 GAID／IDFA 求哈希。模拟器默认已是 UMP 测试设备。[Google Android 测试说明](https://developers.google.com/admob/android/privacy#testing) · [Google iOS 测试说明](https://developers.google.com/admob/ios/privacy#testing)

宿主向共享代码传入当前平台的哈希 ID 和构建标志，Android 可传入 `BuildConfig.DEBUG`，iOS 可用 Swift `#if DEBUG` 选择布尔值。下例的 `isDebug`、设备标识和 SDK Key 均由应用提供：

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
// Debug-only action, after any active consent form has closed:
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val consentState = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

重置／刷新需从前台协程执行。重置仅用于开发，活动表单期间会拒绝，也不会撤销 MAX 初始化；重测 SDK 启动需重启应用进程。`present = true` 仅在需要时展示表单，并应检查返回错误。信息更新在原生请求发出后最多等回调 20 秒，用户正在操作的表单没有期限，重复表单操作返回 Busy。

**MAX 测试模式单独配置。**首次 MAX 初始化前，通过 `MaxConfiguration.testDeviceAdvertisingIds` 填入 Android GAID／iOS IDFA。`MaxStartupOptions.requireTestMode = true` 要求 MAX 报告测试模式后才放行广告，不会替你开启测试模式或配置 UMP。UMP 哈希 ID 与 MAX 广告标识不是同一标识。

**MAX 托管同意：**表单只选择一个所有者。让 MAX 管理启动隐私流程时，提供 HTTPS 隐私政策地址：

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

不要同时运行直接 UMP 刷新／重置操作。重置 MAX 托管流程需重新安装测试应用。ATT 通过 `trackingAuthorization()`／`requestTrackingAuthorization()` 由宿主显式控制，不会自动插入直接 UMP 初始化。符合儿童条件的用户应跳过全部 MAX 初始化与使用，MAX 不提供 child-directed SDK 模式。
