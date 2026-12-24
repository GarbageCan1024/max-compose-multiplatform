# App Open

[初始化](./initialization.md)后，在应用级协程中为[开屏广告位](./placements.md)启动一个协调器。协调器会监听 Android 和 iOS 的前后台切换，在展示前检查 `loadingVisible`。仅在加载页仍然可见时返回 `true`。

```kotlin
import dev.garbage.max.cmp.*
import kotlinx.coroutines.coroutineScope

suspend fun runAppOpen(
    placement: MaxPlacement,
    loadingVisible: () -> Boolean,
) = coroutineScope {
    val ad = MaxAds.fullScreen(MaxFormat.AppOpen, placement)
    val coordinator = MaxAppOpenCoordinator(ad)
    try {
        coordinator.start(
            scope = this,
            options = MaxAppOpenLifecycleOptions(showOnColdStart = true),
            loadingVisible = loadingVisible,
        ).join()
    } finally {
        coordinator.stop()
        ad.close()
    }
}
```

应用切到后台时保留该协程，停止使用此广告位时再取消。

## 展示时机

示例开启了冷启动展示。从允许请求广告起，默认最多等待 2 秒（`MaxAppOpenPolicy.loadingWindow`）。返回前台时只展示已就绪的广告，默认要求应用在后台停留至少 30 秒（`minimumBackground`），且距上次广告关闭至少 2 分钟（`cooldown`）。

| `MaxAppOpenLifecycleOptions` | 默认值 | 行为 |
| --- | --- | --- |
| `preloadOnStart` | `true` | 首次进入前台且允许请求广告时预加载。在前台恢复请求许可时，若缓存为空则补载。 |
| `showOnColdStart` | `false` | 允许在冷启动期间尝试展示一次。 |
| `reloadOnReturn` | `true` | 返回前台时按需补载，包括热启动广告正常关闭后。 |

- 结算等不宜打断的流程开始时调用 `setBlocked(true)`，结束后调用 `setBlocked(false)`。
- 调用 `setSkipAfterAdClick(true)` 后，用户点击广告会跳过下一次返回前台时的展示。该选项默认关闭，关闭时的点击不计入。
- 观察 `returnReports` 可查看广告位、后台停留时间、展示结果或跳过原因。

手动控制时无需调用 `start()`。允许请求广告后可调用 `showAtColdStart`。每次进入后台时调用 `onBackground()`，返回前台时调用 `evaluateReturn`，按需调用 `preload()` 补载。
