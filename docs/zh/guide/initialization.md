# 初始化

先完成 [Android](./android.md) 或 [iOS](./ios.md) 宿主配置。应用进入前台后，在协程中初始化，每个进程一次。使用 Compose 时，将 `AdsRoot` 放在导航容器外层，所有页面共用同一个 `MaxAds` 会话。

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.garbage.max.cmp.*

@Composable
fun AdsRoot(sdkKey: String, googleAppId: String, content: @Composable () -> Unit) {
    LaunchedEffect(sdkKey, googleAppId) {
        MaxAds.initialize(
            MaxConfiguration(
                sdkKey = sdkKey,
                consent = MaxConsentConfiguration(
                    mode = MaxConsentMode.GatherBeforeInitialize,
                    expectedGoogleAppId = googleAppId,
                ),
            ),
        )
    }
    content()
}
```

传入 MAX SDK Key 和当前平台的 Google 应用 ID。`expectedGoogleAppId` 用于核对 Android 清单或 iOS `Info.plist` 中声明的 ID。会话期间保持这两个值不变。

## 何时可以请求广告

默认 [UMP 流程](./consent.md)先更新同意信息，按需展示表单，完成后检查广告请求许可，再决定是否启动 MAX。应用其他内容可以同时显示。

相同配置的并发调用共享同一次初始化。若 MAX 尚未启动且所有调用方都在 UMP 表单展示前取消，迟到的信息更新不会再弹出表单或启动 MAX。表单已经展示时，请保留展示宿主。MAX 接受初始化请求后，取消调用协程无法中断原生初始化。

如果用户在一次成功刷新后又打开隐私设置，默认初始化会等本次选择结束。启动钩子执行完毕后，SDK 会再次检查许可。用户撤回许可后，请等到重新获得许可再重试初始化。

- 手动加载时，观察 `MaxAds.state` 和 `MaxAds.canRequestAds`。等到 `MaxAds.state.value is MaxInitializationState.Ready` 成立且 `MaxAds.canRequestAds.value` 为 `true` 后再请求。
- [Banner](./banner.md) 和 [Native](./native-layouts.md) 组件会观察请求许可。[全屏广告预加载](./full-screen.md)需要按广告位主动发起。
- `MaxStartupOptions.startFromStoredConsent` 默认为 `false`。开启后，本次 UMP 信息更新开始时可使用仍有效的历史许可启动 MAX。许可撤回后，SDK 会阻止加载并清空缓存的广告。

## 初始化失败与重试

默认 UMP 流程等待同意信息更新 20 秒仍无回调时返回 `Failed(Timeout)`。等待前台宿主 2 秒仍不可用时返回 `Failed(NoHost)`。这两种情况下都不会沿用历史许可启动 MAX。请在网络或宿主恢复后重试。MAX **已接受初始化请求后**发生的超时按下文处理。

使用 MAX 托管同意时，SDK 会在启动钩子执行前和 `BeforeSdk` 返回后分别确认前台宿主。若执行钩子时应用切到后台，等待两秒后仍没有可用宿主，初始化会返回 `Failed(NoHost)`。请在 Activity 或场景重新进入前台后重试。

原生初始化调用同步失败并返回 `Configuration` 时，修正配置后可再次调用 `MaxAds.initialize`。一旦原生 SDK 已接受初始化请求，请保持配置不变。

手动设置隐私字段时，若错误提示涉及 `hasUserConsent` 或 `doNotSell`，请按[隐私设置恢复说明](./mediation.md)处理。请勿为恢复加载而猜测用户选择。

非交互式 MAX 初始化最多等待原生回调 40 秒。超时后，使用相同配置和启动选项重试，即可继续等待原来的初始化结果。交互式表单不受此时限约束，请确保有可用的前台 Activity 或场景。

向 Compose 注入自定义管理器的方式见[诊断与依赖注入](./diagnostics.md)。
