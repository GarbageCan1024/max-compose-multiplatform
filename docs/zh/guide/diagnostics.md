# 收入、诊断与注入

## 收入事件

在应用级协程中注册一次 `MaxAds.addRevenueListener`，并保存返回的订阅。回调运行在主线程，宿主提供的 `enqueueRevenue` 应快速入队，在后台持久化和上报。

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

在上报服务的协程作用域内启动一次 `collectRevenue`。如果协程在注册过程中被取消，SDK 会撤销订阅。成功注册后，即使所属协程已取消，也可以在 `finally` 中调用 `close()` 完成注销。

`Paid` 包含美元金额、微单位金额、精度和 MAX 响应信息。价格无效或精度为空时，SDK 会跳过该事件。监听器仅接收订阅期间的回调。页面退出后仍需接收迟到收入时，让订阅随应用的上报服务保留。

`MaxAds.events` 和控制器的 `events` 用于诊断。没有订阅者或持续积压时，事件可能丢失。收入只通过一个入口上报，避免重复计数。奖励使用[单次展示回调](./full-screen.md)。

## 排查广告请求

- 从 `MaxAds.loadTelemetry` 查看尝试 ID、标签、请求来源和结果。通过瀑布流查看各网络的状态、延迟、适配器版本与错误。
- 通过 `MaxAdInfo.instanceId` 关联全屏、Banner 和 Native 同一份素材的加载、展示、点击与收入。按账号归因时，在加载或展示时记录实例 ID 对应的账号。切换账号后仍可能收到之前的 `Paid`，请在回调等待期内保留映射并限制缓存大小。实例 ID 仅在本次应用进程内有效，缺少 ID 时应将收入记为未归因。
- 在 Android 或 iOS 宿主中启用 MAX Ad Review 后，可获取 `MaxAdInfo.adReviewCreativeId`。该 ID 由异步回调提供，生成后会出现在对应素材的后续事件中。
- 调试页面可使用 `MaxSdkDiagnosticsPanel`、`MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` 或 `MaxDiagnosticsLab`。使用与初始化时相同的同意配置，重置操作仅用于调试界面。若 `MaxDiagnosticsLab` 提示全屏广告位参数无效，请检查当前平台的广告位 ID。若提示广告位已被占用，请关闭已有控制器后再试。

测试流量可能没有收入或服务端奖励回调。请针对启用的网络在设备上检查这些回调。

## 注入广告管理器

通过 `LocalMaxAdSource` 提供 `MaxAdManager`，Compose 广告视图和 `rememberMaxAdManager()` 将使用该管理器。`LocalMaxPlacements` 提供广告位查询。无广告界面可使用 `MaxNoOpAds`，自定义嵌入视图可使用 `LocalMaxAdRenderer`。实现 `MaxNativeFeedControls` 的管理器可控制会话、缓存、复用和内存，未实现的操作会报告不可用。
