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

| Mode | How to use it |
| --- | --- |
| Automatic | The default refresh runs while the host is resumed and at least half the Banner is visible. |
| Manual | Increment `refreshKey`. A queued refresh waits for any active load to finish and the Banner to become visible. |
| Timed | Use the `refreshInterval` overload with an interval of 30 to 120 seconds. |

Use `MaxBannerConfiguration` to set attempts, timeout, retry delays and a diagnostics tag. By default, a load allows two attempts within 30 seconds. A failed refresh keeps the displayed ad. After a timeout, the SDK replaces the affected native view when eligible.

When managing platform views in KMP, use `openMaxBannerController` and observe `views` for replacements. Call `enqueueRefresh()` to wait for visibility or `refresh()` to preload even while hidden. Close the controller when its owner ends.
