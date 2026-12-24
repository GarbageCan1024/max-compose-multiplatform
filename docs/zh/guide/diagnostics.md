# 收入与诊断

## 上报广告收入

展示广告前，在应用级协程中启动一次 `collectRevenue`，让页面关闭后仍能收到收入回调。回调运行在主线程，通过 `enqueueRevenue` 将上报任务交给后台处理。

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

使用单一收入监听器和[单次展示奖励回调](./full-screen.md)。`MaxAds.events` 和控制器事件流仅用于诊断，以免漏报或重复统计。

## 排查广告请求

| 目的 | 使用方式 |
| --- | --- |
| 查看加载尝试、请求来源与结果 | `MaxAds.loadTelemetry` |
| 查看各网络的错误和延迟 | `MaxAdInfo.waterfall` |
| 将迟到的收入关联到原广告 | 加载或展示时记录 `MaxAdInfo.instanceId`。该值仅在当前进程内有效，可能为空。 |
| 在 MAX Ad Review 中定位素材 | 启用 Ad Review 后，读取异步返回的 `MaxAdInfo.adReviewCreativeId`。 |
| 查看 SDK、适配器和[同意状态](./consent.md) | 使用 `MaxSdkDiagnosticsPanel(consentConfiguration = consent)`，传入初始化时的同意配置。 |
| 查看事件 | `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` |
| 试用广告位 | 向 `MaxDiagnosticsLab` 传入 `MaxDiagnosticPlacement` 列表。MAX 确认测试模式且允许请求广告时才显示操作按钮。 |

仅在调试版本中显示诊断面板。面板显示发布商标识是否已设置、分群数量与错误码。业务广告位名称和加载标签仍然可见，请避免包含个人信息，分享原始事件前请先脱敏。

若无法创建全屏广告控制器，请核对[当前平台的 ID](./placements.md)，并关闭占用同一格式和广告位的控制器。

## 注入广告管理器

通过 `LocalMaxAdSource` 为子树内的 Compose 视图和 `rememberMaxAdManager()` 提供 `MaxAdManager`。预览无广告页面时可用 `CompositionLocalProvider(LocalMaxAdSource provides MaxNoOpAds) { … }`。直接调用 `MaxAds` 不受该设置影响。

`LocalMaxPlacements` 用于查询广告位，`LocalMaxAdRenderer` 用于自定义嵌入视图，`MaxNativeFeedControls` 用于管理[信息流会话](./native-feeds.md)。
