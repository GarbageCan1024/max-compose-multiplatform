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
- Use a stable key to retain the session across host recreation. Call `MaxAds.nativeFeeds.closeSession("home-feed")` from a coroutine when permanently removing this destination.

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
