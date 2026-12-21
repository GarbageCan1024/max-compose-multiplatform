# Native 信息流与手动预加载

为每个广告项分配稳定的槽位 ID，并传入 [Native 布局](./native-layouts.md)。下例中文章索引为 0，广告索引为 1。占位组件为尚未加载的广告预留高度，使槽位能够进入可见区域。

```kotlin
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.*
import dev.garbage.max.cmp.nativead.MaxNativeAdLayout

@Composable
fun ArticleFeed(
    placement: MaxPlacement,
    layout: MaxNativeAdLayout,
    visible: Boolean,
    article: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    val slotId = "after-article"
    val window = rememberMaxNativeFeedWindow(listState, mapOf(1 to slotId))
    val session = rememberMaxNativeFeed(
        sessionKey = "home-feed",
        placement = placement,
        window = window,
        enabled = visible,
    )
    LazyColumn(state = listState) {
        item(key = "article") { article() }
        item(key = slotId) {
            MaxNativeFeedSlot(session, slotId, layout, placeholder = {
                Spacer(Modifier.height(92.dp))
            })
        }
    }
}
```

动态列表应将当前索引映射到数据模型中的槽位 ID，并在列表项的 `key` 和 `MaxNativeFeedSlot` 中使用同一个 ID。`rememberMaxNativeFeedWindow` 会跟踪 `LazyColumn` 或 `LazyRow` 中可见和相邻的广告槽位。

## 会话生命周期

- 导航切换时若页面仍保留在组合中，通过 `enabled` 传入页面可见性。
- 省略 `sessionKey` 时，组件离开组合后会话自动关闭。
- 需要跨宿主重建保留会话时，使用稳定的键。永久移除该页面时，从协程调用 `MaxAds.nativeFeeds.closeSession("home-feed")`。

## 信息流默认配置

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

通过 `MaxNativePoolPolicy`、`MaxNativeFeedLimits` 和 `MaxNativeRetentionPolicy` 调整限制。多个信息流需要共用容量时，共享同一个 `MaxNativeFeedManager`。暂停并释放广告的会话可在容量允许时恢复原窗口。只有从未附着且未展示的广告可以跨槽位复用，已挂载的视图只在原槽位保留。

## 手动预加载

创建 `MaxNativePool(placement)`，容量须为正整数。调用 `preload()` 预加载，按加载顺序用 `take()` 领取广告。没有就绪广告时返回 `null`。手动领取的每个租约都需在用完后关闭，结束时还要关闭广告池。

默认每条广告在 30 秒内最多尝试两次，仅对暂时性错误重试。调用 `clear()` 可取消待完成的加载与重试等待，之后按需再次调用 `preload()`。
