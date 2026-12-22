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
- `Parked` 会话释放广告并保留句柄。页面恢复时可接替已停用会话的名额。如果所有名额都在使用中，会话会等待容量释放。取消获取会话的协程会释放本次申请。手动管理绑定时，宿主离开后请调用 `binding.close()`。
- 需要跨宿主重建保留会话时，使用稳定的键。永久移除该页面时，从协程调用 `MaxAds.nativeFeeds.closeSession("home-feed")`。
- 同一个 `sessionKey` 对应一套广告位和库存策略。旧宿主解绑后，新配置会替换已停用的会话。仍有宿主绑定或会话处于活动状态时，Compose 会通过 `LoadFailed(Configuration)` 报告冲突。直接调用 `session()` 会收到 `IllegalArgumentException`。两个页面同时使用不同配置时，请分配不同的键。
- 新宿主在 `attachHost()` 成功后接管会话。取消交接时，当前宿主及其事件监听器继续生效。原生视图完成有效挂载后，槽位才进入 `Mounted`。挂载前离开不会消耗槽位。
- 关闭绑定时，管理器会释放该宿主的事件监听器。再次获取会话时请传入新的监听器。即使 `maxInactiveSessions = 0`，等待恢复的活动会话也能接替释放的名额。
- 同一槽位使用等价布局时，可以重新挂载保留的视图，包括重新创建的同款内置模板。改变布局或更换 Android 宿主上下文后，需要重新加载素材并创建视图。
- 停放会话因容量限制被淘汰后，页面再次启用并回到前台时，Compose 会尝试重新申请。主动关闭的会话不会自行重开，旧页面也不会抢占新宿主已接管的键。
- 已挂载的素材达到本地有效期时可以完成当前展示。离开视口再回到保留槽位时会补载。宿主销毁后会释放其保留视图。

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

通过 `readyCount` 观察可用库存。素材过期、发布商用户 ID 变化或请求许可失效时，SDK 会清理无效缓存。入池前被丢弃的素材不会发出 `Loaded`。标识变更后可直接发起新预加载，无需等待旧请求超时。通过 `take()` 领取的租约由调用方负责关闭。


`MaxNativeAd(pool = ...)` 首次遇到空池时会请求一条广告。无填充或渲染失败后，组件会等待补载成功，可稍后调用 `pool.preload()`，无需重建组件。素材过期或被销毁时，组件会释放旧素材，并在广告位可见且宿主已恢复时领取可用的替代素材。手动管理时，请在 `finally` 中关闭租约、广告池和具名会话。广告池的 `clear()` 也会取消尚未进入主线程的请求。