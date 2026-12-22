# 收入与诊断

## 上报广告收入

在应用级协程中启动一次 `collectRevenue`，页面离开后仍可接收收入。回调运行在主线程，宿主提供的 `enqueueRevenue` 只负责入队，持久化和上报放到后台执行。

```kotlin
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAds
import kotlinx.coroutines.awaitCancellation

suspend fun collectRevenue(enqueueRevenue: (MaxAdEvent.Paid) -> Unit) {
    val subscription = MaxAds.addRevenueListener(enqueueRevenue)
    try {
        awaitCancellation()
    } finally {
        subscription.close()
    }
}
```

通过 `event.value` 读取美元金额 `amountUsd`、微单位金额 `valueMicros` 和精度 `precision`，通过 `event.ad` 获取广告网络响应。价格无效或缺少精度时，SDK 会跳过该事件。测试流量可能没有收入。

`MaxAds.events` 和控制器事件流可能丢失事件，仅用于诊断。收入只通过一个监听器上报，奖励使用[单次展示回调](./full-screen.md)。

## 排查广告请求

| 目的 | 使用方式 |
| --- | --- |
| 查看加载尝试、请求来源与结果 | `MaxAds.loadTelemetry` |
| 查看各网络的错误和延迟 | `MaxAdInfo.waterfall` |
| 将迟到的收入关联到原广告 | 加载或展示时记录 `MaxAdInfo.instanceId`。该值仅在当前进程内有效，可能为空。 |
| 在 MAX Ad Review 中定位素材 | 启用 Ad Review 后，读取异步返回的 `MaxAdInfo.adReviewCreativeId`。 |
| 查看 SDK、适配器和[同意状态](./consent.md) | 使用 `MaxSdkDiagnosticsPanel`，传入与初始化时相同的同意配置。 |
| 查看事件或在测试模式下试用广告位 | `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` 或 `MaxDiagnosticsLab` |

仅在调试版本中显示诊断面板。若无法打开广告位，请核对[当前平台的 ID](./placements.md)，并关闭占用同一广告位的控制器。

## 注入广告管理器

通过 `LocalMaxAdSource` 提供 `MaxAdManager`，其作用范围内的 Compose 视图和 `rememberMaxAdManager()` 会使用该管理器。预览无广告页面时，可用 `CompositionLocalProvider(LocalMaxAdSource provides MaxNoOpAds) { … }` 停用广告请求。

`LocalMaxPlacements` 用于查询广告位，`LocalMaxAdRenderer` 用于自定义嵌入视图，`MaxNativeFeedControls` 用于管理[信息流会话](./native-feeds.md)。
