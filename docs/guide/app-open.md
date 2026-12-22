# App Open

Run one coordinator in an app-level coroutine after [initialization](./initialization.md). Pass your [App Open placement](./placements.md) and a callback that returns `true` only while the loading screen is visible. The coordinator observes foreground changes on Android and iOS.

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

Keep this coroutine alive across foreground and background transitions. Cancel it when the app stops using this placement. The example enables cold-start ads. On a return from the background, the coordinator only shows a ready ad.

| Option | Default | Effect |
| --- | --- | --- |
| `preloadOnStart` | `true` | Preload on the first foreground once requests are allowed. Refill an empty cache when permission returns in the foreground. |
| `showOnColdStart` | `false` | Allow one presentation during startup. |
| `reloadOnReturn` | `true` | Replenish the cache on foreground returns, including after a successful warm-start dismissal. |

Pass `MaxAppOpenPolicy` to `MaxAppOpenCoordinator` to change the minimum time in the background (`minimumBackground = 30.seconds`), the cooldown after dismissal (`cooldown = 2.minutes`) or the cold-start wait for an ad (`loadingWindow = 2.seconds`).

- Call `setBlocked(true)` during a checkout or another uninterrupted flow. Call `setBlocked(false)` when it ends.
- `setSkipAfterAdClick(true)` skips the next foreground return after an ad click. This option is off by default.
- Observe `returnReports` for the placement, time away and presentation or skip reason.

For manual control, use `showAtColdStart` once requests are allowed, then pair `onBackground()` with `evaluateReturn`. Use this approach in place of `start()`. With a custom controller, keep `MaxAppOpenEnvironment.requestPermission` and `anotherAdShowing` up to date.
