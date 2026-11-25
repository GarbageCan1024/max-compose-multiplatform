# Native feeds and manual preloading {#native-feeds}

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

Import Compose `height` and `dp` for the placeholder. `adSlotsByIndex` maps current list indexes to stable ad slot IDs; use those same IDs as lazy-list item keys. Keep placement IDs finite and stable, and derive slot IDs from your data model rather than row positions. Reserve placeholder geometry so an unloaded slot can enter the viewport.

The helper derives visible/prefetch/retained ad slots from a LazyColumn/LazyRow. Pass page visibility through `enabled`, even when navigation retains composition. Unkeyed sessions close on disposal; keyed sessions can survive host recreation. Call `MaxAds.nativeFeeds.closeSession("home-feed")` when a keyed destination is permanently discarded.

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

Customize `MaxNativePoolPolicy`, `MaxNativeFeedLimits` and `MaxNativeRetentionPolicy`, and share a custom `MaxNativeFeedManager` across feeds that need the same budgets. Parking releases inventory while retaining the handle; reactivation restores its window when capacity allows. Clear, privacy invalidation and memory pressure invalidate inventory and abandoned work. Only never-attached, unshown creatives are eligible for cross-slot reuse. Mounted same-slot retention keeps the same MAX view.

For manual FIFO preload, create `MaxNativePool`, call `preload`, acquire a lease and close it when done. Native requests use two transient-only attempts and a 30-second total deadline per creative by default. Capacity accepts any positive integer; process feed budgets remain separate. `clear()` cancels in-flight and backoff work and permits a new explicit preload.
