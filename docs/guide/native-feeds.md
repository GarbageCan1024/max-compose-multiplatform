# Native feeds and manual preloading

Use a [Native layout](./native-layouts.md) and one stable slot ID per ad item. Here the article is at index 0 and the ad is at index 1. The placeholder reserves enough space for the unloaded slot to enter the viewport.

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

For a dynamic list, map the current indexes to slot IDs from the data model. Use the same IDs for item keys and `MaxNativeFeedSlot`. `rememberMaxNativeFeedWindow` tracks visible and nearby slots in a `LazyColumn` or `LazyRow`.

## Session lifecycle

- Pass screen visibility to `enabled` when navigation keeps the screen in composition.
- Omit `sessionKey` to close the session when the composable leaves composition.
- A parked session keeps its handle while its ads are released. When the screen becomes active again, it can replace an inactive session. If all slots are active, it waits for capacity. A cancelled acquisition releases its claim. When managing hosts directly, close each binding with `binding.close()` as the host leaves.
- Use a stable key to retain the session across host recreation. Call `MaxAds.nativeFeeds.closeSession("home-feed")` from a coroutine when permanently removing this destination.
- A `sessionKey` identifies one placement and inventory policy. After the host detaches, a changed configuration replaces the inactive session. If the session is active or still bound, Compose reports `LoadFailed(Configuration)` and a direct `session()` call throws `IllegalArgumentException`. Use separate keys for concurrent configurations.
- A replacement host takes over only after a successful `attachHost()`. Cancelling the handoff keeps the current host and its event listener active. A Native slot reaches `Mounted` only after a valid native attachment. Leaving before attachment does not consume the slot.
- When a binding closes, the manager releases that host’s event listener. Supply the new listener when retrieving the session again. A waiting active session can reclaim a free slot even with `maxInactiveSessions = 0`.
- A retained view can return to the same slot with an equivalent layout, including a newly created built-in template. Changing the layout or moving to another Android host context requires a new view and creative.
- When capacity eviction closes a parked session, its Compose screen can request a replacement when enabled and resumed again. Explicitly closed sessions stay closed. A newer owner keeps control of its key.
- An expired mounted creative can finish its current display. Returning to a retained slot after expiry requests a replacement. Destroying the host releases its retained view.

## Feed defaults

| Default policy | Value |
| --- | --- |
| Process occupied / speculative inventory | 6 / 4, including reserved requests |
| Concurrent native requests / session capacity | 2 globally / 3 ads per session |
| Lookahead / retained band | Nearest 1 / 1 ad slot along scroll direction |
| Creative lifetime | 1 hour, or earlier MAX expiration |
| Inactive retention | One eligible anchor; same-slot mounted retention enabled |
| Inactive TTL / count | 30 minutes / 32 sessions |
| Live / parked handle limits | 64 / 64 |
| Cross-session unshown reuse | Off; opt in with `MaxAds.nativeFeeds.setReuseUnshownAds(true)` |
| Reuse cache when enabled | At most 2 eligible ads per placement, within budgets, original age below ¾ of lifetime |

Adjust limits with `MaxNativePoolPolicy`, `MaxNativeFeedLimits` and `MaxNativeRetentionPolicy`. Share a `MaxNativeFeedManager` across feeds that share a budget. A parked session releases its ads and restores its window when capacity allows. Cross-slot reuse is limited to ads that were never attached or shown. A retained view stays in its original slot.

## Manual preloading

Create `MaxNativePool(placement)` with a positive capacity. Call `preload()` and take the next available ad with `take()`. It returns `null` if none is ready. Close each manually acquired lease after use and close the pool when finished.

Each ad gets up to two attempts within 30 seconds by default. Only transient errors trigger a retry. Use `clear()` to cancel pending loads and retry delays, then call `preload()` when ready to load again.

Observe `readyCount` for available inventory. Expiry and changes to the publisher ID or request permission invalidate cached creatives. A result discarded before admission never emits `Loaded`. A new preload after an ID change can start without waiting for the previous request to time out. Once you call `take()`, you own the returned lease and must close it.


`MaxNativeAd(pool = ...)` requests one ad when it first finds an empty pool. After a no-fill or render failure it waits for a successful refill, so you can call `pool.preload()` later without recreating the component. The component releases expired or destroyed creatives and takes available replacements while visible and resumed. For manual ownership, close leases, pools and keyed sessions in `finally`. A pool’s `clear()` also cancels requests waiting for the main thread.