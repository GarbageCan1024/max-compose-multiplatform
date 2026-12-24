# Native feeds and manual preloading

Use a feed session to preload nearby ads in a `LazyColumn` or `LazyRow`, or a [pool](#manual-preloading) to control when ads load.

Map each ad’s list index to a stable slot ID. Reuse the ID as the item key and pass it to `MaxNativeFeedSlot`. This example places a [custom card](./native-layouts.md) at index 1 and reserves space while it loads.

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

- Update the index map when items move. Pass `enabled = false` while a hidden screen remains in composition.
- Omit `sessionKey` to close the session on disposal. To reuse it on return, give each screen a stable, unique key. Detach the previous host before changing the placement or policy for that key.
- When removing a keyed screen permanently, call `MaxAds.nativeFeeds.closeSession("home-feed")` from a coroutine. If you call `attachHost()` manually, close its binding on disposal.

## Feed defaults

| Scope | Default | Configure with |
| --- | --- | --- |
| All feeds | 6 ads, 2 concurrent requests | `MaxNativeFeedManager` |
| Session | Up to 3 ads | `MaxNativePoolPolicy` |
| Scroll window | Prefetch 1 slot ahead and retain 1 behind | `rememberMaxNativeFeedWindow` |
| Inactive session | Retain up to 1 ad | `MaxNativeRetentionPolicy` |

A retained view can return to its original slot with the same layout and compatible host. Cross-slot reuse is off by default. To share eligible ads that have never been attached or shown, call `MaxAds.nativeFeeds.setReuseUnshownAds(true)` from a coroutine.

## Manual preloading

`rememberMaxNativePool` preloads while enabled and resumed, and closes the pool on disposal. Pass visibility to both calls to pause preloading and hide the ad together.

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

If the pool starts empty, `MaxNativeAd` requests one ad. After no fill or a failed render, call `pool.preload()` from a coroutine to refill the pool. Observe `pool.readyCount` for availability.

For a manually owned `MaxNativePool(placement)`, call `preload()` when [requests are allowed](./initialization.md), including after a publisher user ID or permission change. Ads expire after one hour by default or sooner if MAX invalidates them.

- `pool.take()` returns the next `MaxNativeLease` or `null`. Use each lease with one `MaxNativeAd(lease)`. Call `lease.close()` in `finally`, even if its view never attached.
- `pool.clear()` cancels pending loads and releases cached ads. Close a manually created pool with `pool.close()` when its owner leaves. Leases already taken remain your responsibility.
