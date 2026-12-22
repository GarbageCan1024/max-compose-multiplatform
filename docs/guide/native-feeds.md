# Native feeds and manual preloading

Feed sessions preload nearby ads in a `LazyColumn` or `LazyRow`. For a single card, use a [Native layout](./native-layouts.md). To control when ads load, use a [pool](#manual-preloading).

Map each ad’s current index to a stable slot ID. Use that ID as the item key and pass it to `MaxNativeFeedSlot`. Here the ad is at index 1, just below the article. The placeholder reserves space while the ad loads.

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

## Session lifecycle

- Update the index map when items move. If navigation keeps a hidden screen in composition, pass `enabled = false`.
- Omit `sessionKey` to close the session when the screen leaves composition. A stable key lets a returning screen reuse its session. Give concurrent screens different keys. Detach the old host before changing the placement or policy for a key.
- When permanently removing a keyed screen, call `MaxAds.nativeFeeds.closeSession("home-feed")` from a coroutine. If you call `attachHost()` yourself, close the binding with `binding.close()` when its host leaves.

## Feed defaults

By default, feeds share a limit of six ads and two concurrent requests. Each session holds up to three ads, prefetches one slot ahead and retains one behind. Configure capacity with `MaxNativeFeedManager` and `MaxNativePoolPolicy`, lookahead with `rememberMaxNativeFeedWindow` and inactive retention with `MaxNativeRetentionPolicy`.

A retained view can return to its original slot with the same layout and compatible host. Cross-slot reuse is off by default. To share eligible ads that have never been attached or shown, call `MaxAds.nativeFeeds.setReuseUnshownAds(true)` from a coroutine.

## Manual preloading

In Compose, `rememberMaxNativePool` preloads while enabled and resumed, and closes the pool when it leaves composition. Pass visibility to both calls to pause preloading and hide the ad together.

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

When the pool is initially empty, `MaxNativeAd(pool = …)` requests one ad. After no fill or a failed render it waits for fresh inventory. Call `pool.preload()` from a coroutine to refill it. Observe `pool.readyCount` to see how many ads are available.

To manage the pool yourself, create `MaxNativePool(placement)` and call `preload()` after [initialization and consent](./initialization.md). Cached ads are valid for up to one hour by default. MAX may expire them sooner. After a publisher ID or permission change, refill only when requests are allowed.

- `pool.take()` returns the next `MaxNativeLease` or `null`. Use each lease with one `MaxNativeAd(lease)`. Call `lease.close()` in `finally`, even if its view never attached.
- `pool.clear()` cancels pending loads and releases cached ads. Close a manually created pool with `pool.close()` when its owner leaves. Leases already taken remain your responsibility.
