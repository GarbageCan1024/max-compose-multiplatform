# Native 信息流与手动预加载 {#native-feeds}

```kotlin
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp

val window = rememberMaxNativeFeedWindow(listState, adSlotsByIndex)
val session = rememberMaxNativeFeed(
    sessionKey = "home-feed",
    placement = articleNative,
    window = window,
    enabled = homeIsVisible,
)
// In each LazyColumn ad item, with the same stable model-owned slot ID:
MaxNativeFeedSlot(session, slotId, nativeLayout, placeholder = {
    androidx.compose.foundation.layout.Spacer(Modifier.height(92.dp))
})
```

占位代码需导入 Compose 的 `height` 与 `dp`。`adSlotsByIndex` 将当前列表索引映射到稳定广告槽位 ID，懒列表键也使用相同 ID。广告位 ID 应有限且稳定，槽位 ID 来自数据模型，不能使用行位置生成。占位组件需保留尺寸，让尚未加载的槽位进入视口。

辅助函数从 LazyColumn／LazyRow 推导可见、预取与保留的广告槽位。即使导航保留了 Composition，也应通过 `enabled` 传入页面可见性。无键会话在退出 Composition 时关闭；带键会话可跨宿主重建保留。带键页面永久丢弃时，调用 `MaxAds.nativeFeeds.closeSession("home-feed")`。

| 默认策略 | 值 |
| --- | --- |
| 进程占用／推测性库存 | 6／4，包含在途预留 |
| Native 并发请求／会话容量 | 全局 2 个／每会话 3 条 |
| 前方预取／后方保留 | 沿滚动方向最近 1／1 个广告槽位 |
| 素材有效期 | 1 小时，或 MAX 更早过期 |
| 停用保留 | 一个合格锚点，默认保留同槽位已挂载视图 |
| 停用 TTL／数量 | 30 分钟／32 个会话 |
| 活动／停放句柄上限 | 64／64 |
| 跨会话未展示素材复用 | 默认关闭，通过 `MaxAds.nativeFeeds.setReuseUnshownAds(true)` 开启 |
| 开启后的复用缓存 | 每广告位最多 2 条，计入预算，原始加载年龄低于有效期的 ¾ |

通过 `MaxNativePoolPolicy`、`MaxNativeFeedLimits`、`MaxNativeRetentionPolicy` 调整策略；需要共享预算的信息流应共用自定义 `MaxNativeFeedManager`。停放释放库存并保留句柄，激活后在容量允许时恢复窗口。清空、隐私失效与内存压力会使库存及放弃的工作失效。跨槽位复用仅接收从未附着、未展示的素材；同槽位挂载保留则复用同一 MAX 视图。

手动 FIFO 预加载可创建 `MaxNativePool`，调用 `preload`、领取租约并在结束时关闭。Native 默认每条素材最多两次瞬时错误尝试，整个序列期限 30 秒。容量可为任意正整数，信息流进程预算独立生效。`clear()` 取消在途和退避工作，之后可显式重新预加载。
