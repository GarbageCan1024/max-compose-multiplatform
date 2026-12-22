# Banner

Create a [Banner placement](./placements.md) and pass the screen’s visibility to `MaxBanner`. Compose measures the available width and manages the native view.

```kotlin
import androidx.compose.runtime.Composable
import dev.garbage.max.cmp.MaxBannerSize
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxBanner

@Composable
fun HomeBanner(homeBanner: MaxPlacement, homeIsVisible: Boolean, manualRefreshCount: Int) {
    MaxBanner(
        placement = homeBanner,
        size = MaxBannerSize.AnchoredAdaptive,
        visible = homeIsVisible,
        refreshKey = manualRefreshCount,
    )
}
```

Choose `Standard`, `MediumRectangle`, `AnchoredAdaptive` or `InlineAdaptive`. Set `visible = false` when navigation or an overlay hides the ad.

## Refresh

Reserve the full creative size. A standard 320 × 50 dp Banner needs at least 25 dp of visible height at full width to meet the 50% threshold. A parent that compresses the Banner to 8 dp cannot start a visible refresh. Adaptive banners use the height reported by MAX once available.

| Mode | How to use it |
| --- | --- |
| Automatic | The default refresh runs while the host is resumed and at least half the Banner is visible. |
| Manual | Increment `refreshKey`. A queued refresh waits for any active load to finish and the Banner to become visible. |
| Timed | Use the `refreshInterval` overload with an interval of 30 to 120 seconds. |

Use `MaxBannerConfiguration` to set attempts, timeout, retry delays and a diagnostics tag. By default, a load allows two attempts within 30 seconds. With `MaxBannerRefresh.Manual`, the displayed ad stays visible until a replacement succeeds.

If an offscreen request times out, Compose keeps the slot measurable while the native view is absent. Keep the slot in composition to resume automatically when the host is active and at least half of the slot is visible. A queued refresh can then run without another change to `refreshKey`.

When managing platform views in KMP, use `openMaxBannerController` and observe `views` for replacements. Use `enqueueRefresh()` for a refresh that requires both a visible host and a visible window. If the window hides again before loading starts, the queued refresh waits. Use `refresh()` only when you intend to preload even while hidden. A change of inventory invalidates the old controller and its pending requests. Open a new controller after permission returns. Close the controller when its owner ends.

If a refresh returns `Consent`, retry after `MaxAds.canRequestAds` becomes true. If the inventory was invalidated and the controller reports `Closed`, open a new controller. Compose handles this lifecycle automatically.
