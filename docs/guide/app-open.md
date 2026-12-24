# App Open

After [initialization](./initialization.md), run one coordinator for your [App Open placement](./placements.md) in an application scope. On Android and iOS, it observes foreground changes and checks `loadingVisible` before showing an ad. Return `true` only while the loading screen is visible.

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

Keep this coroutine running in the background. Cancel it when the app stops using the placement.

## When ads can appear

The example enables cold-start ads. Once requests are allowed, the coordinator waits up to 2 seconds for an ad (`MaxAppOpenPolicy.loadingWindow`). On return it only shows a ready ad, by default after at least 30 seconds away (`minimumBackground`) and 2 minutes since dismissal (`cooldown`).

| `MaxAppOpenLifecycleOptions` | Default | Effect |
| --- | --- | --- |
| `preloadOnStart` | `true` | Preload on the first foreground once requests are allowed. Refill an empty cache when permission returns in the foreground. |
| `showOnColdStart` | `false` | Allow one presentation during startup. |
| `reloadOnReturn` | `true` | Replenish the cache on foreground returns, including after a successful warm-start dismissal. |

- Call `setBlocked(true)` during a checkout or another uninterrupted flow. Call `setBlocked(false)` when it ends.
- Call `setSkipAfterAdClick(true)` to skip one foreground return after an ad click. Clicks while this option is off (the default) do not count.
- Observe `returnReports` for the placement, time away and presentation or skip reason.

For manual control, omit `start()`. Call `showAtColdStart` once requests are allowed. Pair `onBackground()` with `evaluateReturn` on each return and call `preload()` to refill the cache.
