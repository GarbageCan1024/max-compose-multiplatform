# Native 信息流与手动预加载

信息流会话会预加载 `LazyColumn` 或 `LazyRow` 中临近的广告。单张卡片可直接使用 [Native 布局](./native-layouts.md)。如需控制加载时机，请使用[广告池](#手动预加载)。

把广告项的当前索引映射到稳定的槽位 ID，列表项的 `key` 和 `MaxNativeFeedSlot` 使用同一 ID。下例中广告紧跟文章，索引为 1。占位组件为加载中的广告预留高度。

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

## 会话生命周期

- 列表项移动时更新索引映射。导航切换后页面仍保留在组合中时，传入 `enabled = false` 暂停隐藏页面的会话。
- 省略 `sessionKey` 时，页面离开组合后会话自动关闭。使用稳定的键可以在返回页面时复用会话。不同页面同时展示时请分别设键。要修改同一个键对应的广告位或策略，请先解绑旧宿主。
- 永久移除具名页面时，在协程中调用 `MaxAds.nativeFeeds.closeSession("home-feed")`。如果自行调用了 `attachHost()`，宿主离开时请调用 `binding.close()`。

## 信息流默认配置

默认管理器在多个信息流之间共享 6 条广告的容量，最多同时加载 2 条。每个会话最多持有 3 条，沿滚动方向向前预取 1 个槽位、向后保留 1 个。可通过 `MaxNativeFeedManager`、`MaxNativePoolPolicy` 和 `rememberMaxNativeFeedWindow` 调整，使用 `MaxNativeRetentionPolicy` 控制页面停用后保留的广告。

布局相同且宿主兼容时，保留的视图可以回到原槽位。跨槽位复用默认关闭。在协程中调用 `MaxAds.nativeFeeds.setReuseUnshownAds(true)` 后，可复用从未挂载且未展示过的合格素材。

## 手动预加载

Compose 中的 `rememberMaxNativePool` 在启用且宿主恢复到前台时预加载，离开组合时自动关闭广告池。将页面可见性同时传给两个组件，便可在隐藏广告时暂停预加载。

```kotlin
import androidx.compose.runtime.Composable
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxNativeAd
import dev.garbage.max.cmp.compose.rememberMaxNativePool

@Composable
fun ArticleCard(placement: MaxPlacement, visible: Boolean) {
    val pool = rememberMaxNativePool(placement, preloadCount = 2, enabled = visible)
    MaxNativeAd(pool = pool, visible = visible)
}
```

首次遇到空池时，`MaxNativeAd(pool = …)` 会请求一条广告。无填充或渲染失败后，组件会等待新素材。在协程中调用 `pool.preload()` 可补充库存，通过 `pool.readyCount` 可观察可用数量。

要自行管理广告池，可创建 `MaxNativePool(placement)`，在[初始化完成且允许请求](./initialization.md)后调用 `preload()`。素材默认有效期为 1 小时，MAX 可能使其提前过期。发布商用户 ID 或请求许可变化后，请在允许请求时重新预加载。

- `pool.take()` 按顺序返回下一个 `MaxNativeLease`，没有可用广告时返回 `null`。每个租约仅供一个 `MaxNativeAd(lease)` 使用。用完后在 `finally` 中调用 `lease.close()`，即使视图从未挂载。
- `pool.clear()` 取消待完成的加载并释放缓存。自行创建的广告池应在宿主离开时调用 `pool.close()` 关闭。已领取的租约仍需单独关闭。
