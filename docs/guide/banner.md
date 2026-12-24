# Banner

In `commonMain`, pass a [placement](./placements.md) to `MaxBanner(placement = homeBanner, visible = homeIsVisible)` for automatic refresh. For manual refresh, increment `refreshCount` in the example below.

```kotlin
import androidx.compose.runtime.Composable
import dev.garbage.max.cmp.MaxBannerRefresh
import dev.garbage.max.cmp.MaxBannerSize
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxBanner

@Composable
fun HomeBanner(placement: MaxPlacement, homeIsVisible: Boolean, refreshCount: Int) {
    MaxBanner(
        placement = placement,
        size = MaxBannerSize.AnchoredAdaptive,
        refresh = MaxBannerRefresh.Manual,
        visible = homeIsVisible,
        refreshKey = refreshCount,
    )
}
```

Set `visible = false` when navigation or an overlay hides the ad. Leaving composition releases the Banner. Reserve enough space for the selected size.

| `MaxBannerSize` | Space to reserve |
| --- | --- |
| `Standard` (default) | 320 × 50 dp, or 728 × 90 dp when at least 728 dp wide |
| `MediumRectangle` | 300 × 250 dp |
| `AnchoredAdaptive` | Available width and a height determined by MAX |
| `InlineAdaptive(maximumHeightDp = 90)` | Available width with a configurable height limit of at least 32 dp |

## Refresh

Compose refreshes while the host is resumed, `visible` is true and at least half the Banner area is visible.

| Mode | Configuration |
| --- | --- |
| Automatic | `MaxBannerRefresh.Automatic` lets MAX manage the refresh schedule. |
| Manual | `MaxBannerRefresh.Manual` loads the first ad automatically. Change `refreshKey` to request a replacement. The current ad stays visible until the new one loads. |
| Timed | Use the `refreshInterval` overload with 30–120 seconds, for example `MaxBanner(placement = homeBanner, refreshInterval = 60.seconds)`. Import `kotlin.time.Duration.Companion.seconds`. |

While the Banner is hidden or loading, multiple `refreshKey` changes can become one pending refresh. In timed mode, the timer restarts when the Banner becomes visible again.

For a custom load policy, pass `configuration = MaxBannerConfiguration(...)`. The defaults allow two attempts within 30 seconds, with a 2-second delay before retrying. Use `loadTag` to identify requests in [diagnostics](./diagnostics.md).

For platform views, use `openMaxBannerController`, observe `views` and forward visibility through `setVisible`. Use `enqueueRefresh()` to wait for visibility or `refresh()` to allow offscreen loading. Call `close()` in `finally`. If a consent or publisher change closes the controller, reopen it when requests are allowed.
