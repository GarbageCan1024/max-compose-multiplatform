# Native 信息流与手动预加载

使用信息流会话预加载 `LazyColumn` 或 `LazyRow` 中临近的广告。如需控制加载时机，请使用[广告池](#手动预加载)。

将广告项的列表索引映射到稳定的槽位 ID，列表项的 `key` 和 `MaxNativeFeedSlot` 使用同一 ID。下例在索引 1 处插入[自定义卡片](./native-layouts.md)，并在加载时预留高度。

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

- 列表项移动时更新索引映射。隐藏页面仍在组合中时，传入 `enabled = false` 暂停会话。
- 省略 `sessionKey` 时，页面离开组合后会话自动关闭。要在返回时复用会话，请为每个页面设置稳定且唯一的键。修改该键对应的广告位或策略前，先解绑旧宿主。
- 永久移除设有 `sessionKey` 的页面时，在协程中调用 `MaxAds.nativeFeeds.closeSession("home-feed")`。若手动调用 `attachHost()`，宿主离开时请关闭绑定。

## 信息流默认配置

| 范围 | 默认值 | 配置方式 |
| --- | --- | --- |
| 所有信息流 | 共 6 条广告，最多同时请求 2 条 | `MaxNativeFeedManager` |
| 单个会话 | 最多 3 条广告 | `MaxNativePoolPolicy` |
| 滚动窗口 | 沿滚动方向向前预取 1 个槽位、向后保留 1 个 | `rememberMaxNativeFeedWindow` |
| 停用的会话 | 最多保留 1 条广告 | `MaxNativeRetentionPolicy` |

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

广告池初始为空时，`MaxNativeAd` 会请求一条广告。无填充或渲染失败后，可在协程中调用 `pool.preload()` 补载。通过 `pool.readyCount` 观察可用数量。

自行创建 `MaxNativePool(placement)` 时，请在[允许请求](./initialization.md)后调用 `preload()`。发布商用户 ID 或请求许可变化后也需按此条件补载。素材默认有效期为 1 小时，MAX 可能使其提前过期。

- `pool.take()` 按顺序返回下一个 `MaxNativeLease`，没有可用广告时返回 `null`。每个租约仅供一个 `MaxNativeAd(lease)` 使用。用完后在 `finally` 中调用 `lease.close()`，即使视图从未挂载。
- `pool.clear()` 取消待完成的加载并释放缓存。自行创建的广告池应在宿主离开时调用 `pool.close()` 关闭。已领取的租约仍需单独关闭。
