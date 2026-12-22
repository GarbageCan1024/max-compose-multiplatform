# Banner

Pass a [placement](./placements.md) to `MaxBanner` in `commonMain`. For automatic refresh, use `MaxBanner(placement = homeBanner, visible = homeIsVisible)`. To control refreshes yourself, use `Manual` and increment `refreshCount` each time you want a new ad.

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

Set `visible = false` when navigation or an overlay hides the ad. Compose measures the available width, manages the native view and releases it when the Banner leaves composition.

| `MaxBannerSize` | Space to reserve |
| --- | --- |
| `Standard` (default) | 320 × 50 dp, or 728 × 90 dp when at least 728 dp wide |
| `MediumRectangle` | 300 × 250 dp |
| `AnchoredAdaptive` | Available width and a height determined by MAX |
| `InlineAdaptive(maximumHeightDp = 90)` | Available width with a configurable height limit of at least 32 dp |

## Refresh

Leave enough space for the full ad. Compose refreshes while the host is resumed, `visible` is true and at least half the Banner area is visible.

| Mode | Configuration |
| --- | --- |
| Automatic | `MaxBannerRefresh.Automatic` lets MAX manage the refresh schedule. |
| Manual | `MaxBannerRefresh.Manual` loads the first ad automatically. Change `refreshKey` to request a replacement. The current ad stays visible until the new one loads. |
| Timed | Use the `refreshInterval` overload with 30–120 seconds, for example `MaxBanner(placement = homeBanner, refreshInterval = 60.seconds)`. Import `kotlin.time.Duration.Companion.seconds`. |

A pending refresh waits for the current load to finish and the Banner to become visible. Keep the Banner in composition to resume when it returns to view.

For a custom load policy, pass `configuration = MaxBannerConfiguration(...)`. The defaults allow two attempts within 30 seconds, with a 2-second delay before retrying. Use `loadTag` to identify requests in [diagnostics](./diagnostics.md).

If you manage the native view in a KMP platform source set, use `openMaxBannerController` and observe `views` for replacements. Call `setVisible` when the host visibility changes. `enqueueRefresh()` waits for visibility, while `refresh()` also allows offscreen loading. Call `close()` in `finally`. If the controller enters `Closed` after a consent or publisher change, open a new one once requests are allowed.
