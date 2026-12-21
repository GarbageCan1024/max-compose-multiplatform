# 收入、诊断与注入

## 收入事件

在应用级作用域中收集 `MaxAds.events`。下例的 `appScope`、`reportRevenue` 和 `recordAdEvent` 由宿主提供。

```kotlin
import dev.garbage.max.cmp.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

appScope.launch {
    MaxAds.events.collect { event ->
        when (event) {
            is MaxAdEvent.Paid -> reportRevenue(event.ad, event.value)
            else -> recordAdEvent(event)
        }
    }
}
```

`Paid` 事件包含美元金额、微单位金额、精度和 MAX 响应信息。价格无效或精度为空时，SDK 会跳过该事件。也可调用 `MaxAds.addRevenueListener` 订阅，使用结束后关闭订阅。请选择一种上报方式，避免重复统计。

## 排查广告请求

- 从 `MaxAds.loadTelemetry` 查看尝试 ID、标签、请求来源和结果。通过瀑布流查看各网络的状态、延迟、适配器版本与错误。
- 使用 Native 实例 ID 关联同一广告的加载、点击、展示与收入事件。
- 在 Android 宿主中启用 MAX Ad Review 后，可获取 `MaxAdInfo.adReviewCreativeId`。该 ID 由异步回调提供，生成后会出现在对应素材的后续事件中。
- 调试页面可使用 `MaxSdkDiagnosticsPanel`、`MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` 或 `MaxDiagnosticsLab`。使用与初始化时相同的同意配置，重置操作仅用于调试界面。

测试流量可能没有收入或服务端奖励回调。请针对启用的网络在设备上检查这些回调。

## 注入广告管理器

通过 `LocalMaxAdSource` 提供 `MaxAdManager`，Compose 广告视图和 `rememberMaxAdManager()` 将使用该管理器。`LocalMaxPlacements` 提供广告位查询。无广告界面可使用 `MaxNoOpAds`，自定义嵌入视图可使用 `LocalMaxAdRenderer`。实现 `MaxNativeFeedControls` 的管理器可控制会话、缓存、复用和内存，未实现的操作会报告不可用。
