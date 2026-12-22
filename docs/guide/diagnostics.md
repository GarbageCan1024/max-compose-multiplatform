# Revenue and diagnostics

## Report revenue

Start `collectRevenue` once in an application coroutine so the listener outlives individual screens. The callback runs on the main thread. Have `enqueueRevenue` queue work for background processing.

```kotlin
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAds
import kotlinx.coroutines.awaitCancellation

suspend fun collectRevenue(enqueueRevenue: (MaxAdEvent.Paid) -> Unit) {
    val subscription = MaxAds.addRevenueListener(enqueueRevenue)
    try {
        awaitCancellation()
    } finally {
        subscription.close()
    }
}
```

Use `event.value.amountUsd`, `valueMicros` and `precision` for reporting. `event.ad` describes the network response. The SDK skips invalid prices and missing precision. Test traffic may omit revenue.

Use `MaxAds.events` and controller event streams for diagnostics only. They can drop events. Report revenue through a single listener and grant rewards through the [per-show callback](./full-screen.md).

## Inspect a request

| Goal | API |
| --- | --- |
| Check attempts, sources and results | `MaxAds.loadTelemetry` |
| Find network errors and latency | `MaxAdInfo.waterfall` |
| Match a late revenue event to its original ad | Record `MaxAdInfo.instanceId` at load or display. It is local to the current process and may be absent. |
| Identify a creative in MAX Ad Review | Enable Ad Review and read `MaxAdInfo.adReviewCreativeId` when available. |
| Check SDK, adapters and [consent](./consent.md) | `MaxSdkDiagnosticsPanel` with the same consent configuration used at startup |
| Inspect events or try a placement in test mode | `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` or `MaxDiagnosticsLab` |

Keep diagnostic panels in debug builds. If a placement cannot open, check the [platform ID](./placements.md) and close any existing controller for the same unit.

## Provide a custom manager

Supply a `MaxAdManager` through `LocalMaxAdSource`. Compose views and `rememberMaxAdManager()` use it within that subtree. For an ad-free preview, use `CompositionLocalProvider(LocalMaxAdSource provides MaxNoOpAds) { … }`. This disables ad requests.

Use `LocalMaxPlacements` for placement lookup, `LocalMaxAdRenderer` for embedded views and `MaxNativeFeedControls` for [feed sessions](./native-feeds.md).
