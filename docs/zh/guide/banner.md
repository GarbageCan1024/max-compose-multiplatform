# Banner {#banner}

```kotlin
MaxBanner(
    placement = homeBanner,
    size = MaxBannerSize.AnchoredAdaptive,
    visible = homeIsVisible,
    refreshKey = manualRefreshCount,
)
```

支持 `Standard`、`MediumRectangle`、`AnchoredAdaptive`、`InlineAdaptive`。Compose 测量可用宽度并管理视图／控制器生命周期。原生自动刷新仅在宿主活动且 Banner 至少一半可见时运行；导航或遮罩隐藏广告时应设置 `visible = false`。

递增 `refreshKey` 请求手动刷新，UI 刷新会等待在途加载和隐藏阶段。宿主计时刷新可使用 30～120 秒的 `refreshInterval`。`MaxBannerConfiguration` 提供尝试次数、加载总期限、退避和遥测标签。刷新失败保留当前素材，原生视图超时后会在符合条件时退役并替换。控制器 `refresh()` 属于显式预加载，可在隐藏时执行；`enqueueRefresh()` 会等待可见。

KMP 应用的平台视图互操作可使用 `openMaxBannerController`，观察 `views` 替换视图，并在所有者结束时关闭控制器。
