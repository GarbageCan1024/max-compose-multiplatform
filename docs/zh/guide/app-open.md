# App Open

[初始化](./initialization.md)后，在应用级协程中启动一个协调器。传入[开屏广告位](./placements.md)和可见性回调，仅在加载页仍然可见时返回 `true`。协调器会自动监听 Android 和 iOS 的前后台切换。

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

应用切到后台时保留该协程，停止使用此广告位时再取消。示例开启了冷启动展示。从后台返回时，协调器只展示已就绪的广告。

| 配置 | 默认值 | 行为 |
| --- | --- | --- |
| `preloadOnStart` | `true` | 首次进入前台且允许请求广告时预加载。在前台恢复请求许可时，若缓存为空则补载。 |
| `showOnColdStart` | `false` | 允许在冷启动期间尝试展示一次。 |
| `reloadOnReturn` | `true` | 返回前台时按需补载，包括热启动广告正常关闭后。 |

可向 `MaxAppOpenCoordinator` 传入 `MaxAppOpenPolicy`，调整最短后台停留时间（`minimumBackground = 30.seconds`）、广告关闭后的冷却时间（`cooldown = 2.minutes`）及冷启动等待广告的时长（`loadingWindow = 2.seconds`）。

- 结算等不宜打断的流程开始时调用 `setBlocked(true)`，结束后调用 `setBlocked(false)`。
- `setSkipAfterAdClick(true)` 可在用户点击广告后跳过下一次返回前台时的展示。此选项默认关闭。
- 观察 `returnReports` 可查看广告位、后台停留时间、展示结果或跳过原因。

如需手动控制，可在允许请求广告后调用 `showAtColdStart`，之后在进入后台时调用 `onBackground()`，返回前台时调用 `evaluateReturn`。手动模式无需调用 `start()`。注入自定义控制器时，请实时更新 `MaxAppOpenEnvironment` 的 `requestPermission` 和 `anotherAdShowing`。
