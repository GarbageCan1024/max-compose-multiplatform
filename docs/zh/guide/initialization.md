# 初始化

完成 [Android](./android.md) 或 [iOS](./ios.md) 宿主配置后，每个应用进程初始化一次。应用进入前台后，在导航容器外层调用下面的 `commonMain` 组件。传入 MAX SDK Key 和当前平台的 Google 应用 ID。可选参数 `expectedGoogleAppId` 用于核对应用清单或 `Info.plist` 中的 ID。

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.garbage.max.cmp.*

@Composable
fun AdsRoot(
    sdkKey: String,
    googleAppId: String,
    onFailure: (MaxAdError) -> Unit,
    retryKey: Int = 0,
    content: @Composable () -> Unit,
) {
    LaunchedEffect(sdkKey, googleAppId, retryKey) {
        val result = MaxAds.initialize(
            MaxConfiguration(
                sdkKey = sdkKey,
                consent = MaxConsentConfiguration(expectedGoogleAppId = googleAppId),
            ),
        )
        if (result is MaxInitializationState.Failed) onFailure(result.error)
    }
    content()
}
```

默认流程会先更新 UMP 同意信息，按需展示表单，再检查广告请求许可。只有 UMP 允许请求广告，SDK 才会启动 MAX。应用的其他内容可以同时显示。其他模式和测试设备配置见[同意管理与 UMP 测试](./consent.md)。

## 何时可以请求广告

[Banner](./banner.md) 和 [Native](./native-layouts.md) 组件会自动观察请求许可。手动加载和[全屏广告预加载](./full-screen.md)需要同时满足 `MaxAds.state.value is MaxInitializationState.Ready` 和 `MaxAds.canRequestAds.value`。初始化后，请求许可仍可能变化，例如用户打开隐私设置时。

## 初始化失败与重试

在 `onFailure` 中查看 `error.kind` 和 `error.message`。解决问题后，递增 `retryKey` 即可重试。在 Compose 外部，可从前台协程再次调用 `MaxAds.initialize`。

| 错误 | 处理方式 |
| --- | --- |
| `NoHost` | SDK 最多等待 2 秒。请在 Activity 恢复前台或 iOS 仅有一个活跃展示窗口时重试。 |
| `Busy` | 等当前广告或隐私提示关闭后重试。 |
| `Consent` | 查看 `MaxAds.consent.value`，获得请求许可后再试。 |
| `Timeout` | UMP 信息更新超过 20 秒时，请检查网络。如果 MAX 已经启动，请使用相同配置和启动选项重试，继续等待原来的回调。非交互式 MAX 初始化每次最多等待 40 秒。 |
| `Configuration` | 检查 SDK Key、平台 ID 和[发布商配置](./mediation.md)。MAX 接受初始化请求后，请在本进程内保持配置和启动选项不变。 |

交互式表单不设超时。表单关闭前，请保持展示宿主可用。
