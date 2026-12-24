# Banner

在 `commonMain` 中将[广告位](./placements.md)传给 `MaxBanner(placement = homeBanner, visible = homeIsVisible)` 即可自动刷新。手动刷新时，按下例递增 `refreshCount`。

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

页面切换或遮罩挡住广告时，将 `visible` 设为 `false`。Banner 离开组合时自动释放资源。请按所选尺寸预留空间。

| `MaxBannerSize` | 预留空间 |
| --- | --- |
| `Standard`（默认） | 320 × 50 dp，可用宽度达到 728 dp 时使用 728 × 90 dp |
| `MediumRectangle` | 300 × 250 dp |
| `AnchoredAdaptive` | 占用可用宽度，高度由 MAX 决定 |
| `InlineAdaptive(maximumHeightDp = 90)` | 占用可用宽度，可配置的高度上限至少为 32 dp |

## 刷新方式

宿主处于 `RESUMED` 状态、`visible` 为 `true` 且 Banner 至少有一半面积可见时，Compose 才会刷新广告。

| 方式 | 配置 |
| --- | --- |
| 自动 | `MaxBannerRefresh.Automatic` 由 MAX 安排刷新时间。 |
| 手动 | `MaxBannerRefresh.Manual` 会自动加载首条广告。修改 `refreshKey` 请求下一条广告，新广告加载成功前保留当前广告。 |
| 定时 | 使用带 `refreshInterval` 的重载，间隔为 30～120 秒。例如 `MaxBanner(placement = homeBanner, refreshInterval = 60.seconds)`，需导入 `kotlin.time.Duration.Companion.seconds`。 |

Banner 隐藏或加载期间，多次修改 `refreshKey` 可能合并为一次待执行的刷新。定时刷新会在 Banner 恢复可见后重新计时。

如需自定义加载策略，可传入 `configuration = MaxBannerConfiguration(...)`。默认在 30 秒内最多尝试两次，重试前等待 2 秒。使用 `loadTag` 可在[诊断](./diagnostics.md)中识别请求。

自行管理原生视图时，使用 `openMaxBannerController`，观察 `views` 获取视图，并用 `setVisible` 同步可见性。`enqueueRefresh()` 等待广告可见，`refresh()` 允许在屏幕外加载。请在 `finally` 中调用 `close()`。若同意状态或发布商设置变更导致控制器关闭，允许请求后再重新创建。
