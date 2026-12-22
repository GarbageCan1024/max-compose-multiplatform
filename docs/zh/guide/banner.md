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

请为素材预留完整尺寸。以 320 × 50 dp 标准 Banner 为例，宽度完全可见时，至少需要 25 dp 的可见高度才能达到 50% 的阈值。父布局把广告压缩到 8 dp 时不会启动可见刷新。自适应广告在 MAX 返回尺寸后按实际高度计算。

| 方式 | 用法 |
| --- | --- |
| 自动 | 默认方式。仅在宿主处于恢复状态且 Banner 至少一半可见时刷新。 |
| 手动 | 递增 `refreshKey`。排队的刷新会等到当前加载结束且 Banner 可见时执行。 |
| 定时 | 使用带 `refreshInterval` 的重载，间隔为 30～120 秒。 |

通过 `MaxBannerConfiguration` 设置尝试次数、超时、重试间隔和诊断标签。默认在 30 秒内最多尝试两次。使用 `MaxBannerRefresh.Manual` 时，已有广告会保留到新广告加载成功。

如果广告滚出屏幕后加载超时，原生视图会被移除，Compose 仍会测量广告位。保持该广告位在组合中，宿主恢复活动且广告位至少一半可见时，SDK 会自动重建视图。已排队的刷新无需再次修改 `refreshKey`。

在 KMP 项目中自行管理平台视图时，使用 `openMaxBannerController`，并观察 `views` 获取替换后的视图。`enqueueRefresh()` 会等待宿主和窗口均可见。若请求启动前窗口再次隐藏，刷新会继续排队。仅在确实需要隐藏预加载时使用 `refresh()`。库存变更后，旧控制器及其待处理请求会失效，请在允许请求广告后重新创建控制器。使用结束后关闭控制器。

刷新返回 `Consent` 时，请在 `MaxAds.canRequestAds` 恢复为 `true` 后重新发起刷新。如果库存失效导致控制器进入 `Closed`，请重新创建控制器。Compose 组件会自动管理这一生命周期。
