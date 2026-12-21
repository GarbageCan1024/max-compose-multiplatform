# Banner

创建 [Banner 广告位](./placements.md)，将页面的可见状态传给 `MaxBanner`。Compose 测量可用宽度并管理原生视图。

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

可选尺寸有 `Standard`、`MediumRectangle`、`AnchoredAdaptive` 和 `InlineAdaptive`。页面切换或遮罩隐藏广告时，将 `visible` 设为 `false`。

## 刷新方式

| 方式 | 用法 |
| --- | --- |
| 自动 | 默认方式。仅在宿主处于恢复状态且 Banner 至少一半可见时刷新。 |
| 手动 | 递增 `refreshKey`。排队的刷新会等到当前加载结束且 Banner 可见时执行。 |
| 定时 | 使用带 `refreshInterval` 的重载，间隔为 30～120 秒。 |

通过 `MaxBannerConfiguration` 设置尝试次数、超时、重试间隔和诊断标签。默认在 30 秒内最多尝试两次。刷新失败时保留已显示的广告。加载超时后，SDK 会在满足加载条件时替换相应的原生视图。

在 KMP 项目中自行管理平台视图时，使用 `openMaxBannerController`，并观察 `views` 获取替换后的视图。`enqueueRefresh()` 会等待可见，`refresh()` 在隐藏时也可主动预加载。使用结束后关闭控制器。
