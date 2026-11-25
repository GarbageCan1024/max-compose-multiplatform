# 初始化 {#initialization}

从宿主配置创建稳定的配置对象，在前台协程中初始化一次。所有页面共享进程内同一个 MAX 会话：

```kotlin
import androidx.compose.runtime.*
import dev.garbage.max.cmp.*
import dev.garbage.max.cmp.compose.*

@Composable
fun AdsRoot(configuration: MaxConfiguration, content: @Composable () -> Unit) {
    val manager: MaxAdManager = MaxAds
    LaunchedEffect(manager, configuration) {
        manager.initialize(configuration)
    }
    CompositionLocalProvider(LocalMaxAdSource provides manager) {
        content()
    }
}

val configuration = MaxConfiguration(
    sdkKey = hostSdkKey,
    consent = MaxConsentConfiguration(
        mode = MaxConsentMode.GatherBeforeInitialize,
        expectedGoogleAppId = hostGoogleAppId,
    ),
)
```

`hostSdkKey`、`hostGoogleAppId` 均由应用提供，`expectedGoogleAppId` 用于校验原生声明。依赖广告的操作应等待 `MaxInitializationState.Ready` 和 `MaxAds.canRequestAds`；Compose 广告视图已经观察请求许可。

默认直接 UMP 流程会更新同意信息、按需展示表单，等待表单完成后检查 UMP 的 `canRequestAds`，再启动 MAX。`startFromStoredConsent` 默认关闭；显式开启后，可在本次信息请求发出后使用有效的已存许可启动。后续撤回导致请求不再获准时，会阻止加载并使缓存失效。初始化本身不会为全部广告位预加载。

非交互原生初始化等待回调最多 40 秒，超时后使用相同配置和启动选项重试，封装会继续等待原始初始化。MAX 托管交互式同意没有该 UI 期限。需保持 Activity／Scene 可用于前台展示。
