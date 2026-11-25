# 收入、诊断与注入 {#revenue-and-diagnostics}

```kotlin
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

`appScope` 和上报函数由宿主提供。收入事件包含原生美元金额、微单位金额、精度和 MAX 响应信息，无效价格或空精度不会产生收入事件。也可使用 `addRevenueListener` 订阅，结束时关闭订阅。Native 实例 ID 可关联加载／点击／展示／收入事件，瀑布流包含网络状态、延迟、适配器／SDK 版本与错误。测试流量可能没有收入或服务端奖励回调。

通过 `MaxAds.loadTelemetry` 观察尝试 ID、标签、来源和终态。开发界面可使用 `MaxSdkDiagnosticsPanel(manager = …, consentConfiguration = …)`、`MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` 或 `MaxDiagnosticsLab`，传入与启动相同的 UMP 配置，重置／调试操作不放入生产界面。

Android 的 `MaxAdInfo.adReviewCreativeId` 来自 MAX 的异步 Ad Review 监听回调，ID 生成前为 null，之后的事件／信息快照会在可用时包含该 ID。宿主需启用原生 Ad Review 接入才能收到这些回调。ID 按原生素材关联，下一条广告加载后的迟到回调也不会串到新素材。

通过 `LocalMaxAdSource` 提供 `MaxAdManager`，`rememberMaxAdManager()` 与 Compose 广告视图会使用该管理器。`LocalMaxPlacements` 提供广告位查询，`MaxNoOpAds` 支持无广告界面，`LocalMaxAdRenderer` 可为自定义后端提供嵌入视图。可选的 `MaxNativeFeedControls` 提供会话、库存、复用和内存控制，缺少的能力会报告不可用，不会暗中调用 MAX 单例。
