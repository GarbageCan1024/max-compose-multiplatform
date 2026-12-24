# 初始化

完成 [Android](./android.md) 或 [iOS](./ios.md) 配置后，在前台初始化 MAX，每个进程一次。若 SDK Key 由服务端下发，等取得非空值后再初始化。在 `commonMain` 的导航容器外层调用 `AdsRoot`。可选参数 `expectedGoogleAppId` 用于核对清单或 `Info.plist` 中的 Google 应用 ID。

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

[UMP](./consent.md) 更新同意信息和按需展示表单时，应用可正常渲染。默认情况下，只有 UMP 允许请求广告后才会启动 MAX。

## 何时可以请求广告

[Banner](./banner.md) 和 [Native](./native-layouts.md) 自动观察请求许可。手动加载和[预加载](./full-screen.md)时，请等 `MaxAds.canRequestAds.value` 为 `true`。该值已包含 `Ready` 检查，打开隐私设置时可能变化。

## 初始化失败与重试

在 `onFailure` 中查看 `error.kind` 和 `error.message`。解决问题后递增 `retryKey` 重试。在 Compose 外，可从前台协程再次调用 `MaxAds.initialize`。

| 错误 | 处理方式 |
| --- | --- |
| `NoHost` | SDK 最多等待 2 秒。请在 Activity 恢复前台或 iOS 仅有一个活跃展示窗口时重试。 |
| `Busy` | 等当前广告或隐私提示关闭后重试。 |
| `Consent` | 查看 `MaxAds.consent.value`，获得请求许可后再试。 |
| `Timeout` | UMP 信息更新超时（20 秒）时，请检查网络。非交互式 MAX 初始化超时（每次 40 秒）时，请使用相同配置和启动选项重试，继续等待原回调。 |
| `Configuration` | 检查 SDK Key、平台 ID 和[发布商配置](./mediation.md)。MAX 接受初始化请求后，请在本进程内保持配置和启动选项不变。 |

交互式表单不设超时。表单关闭前，请保持展示宿主可用。
