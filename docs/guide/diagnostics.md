# Revenue and diagnostics

## Report revenue

Before showing ads, start `collectRevenue` once in an application coroutine to receive late callbacks. Use `enqueueRevenue` to move work off the main thread.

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

Read `amountUsd`, `valueMicros` and `precision` from `event.value` and the network response from `event.ad`. Invalid prices and missing precision are skipped. Test traffic may omit revenue.

Use one revenue listener and the [per-show reward callback](./full-screen.md). Reserve `MaxAds.events` and controller streams for diagnostics to avoid missing or double-counting events.

## Inspect a request

| Goal | API |
| --- | --- |
| Check attempts, sources and results | `MaxAds.loadTelemetry` |
| Find network errors and latency | `MaxAdInfo.waterfall` |
| Match a late revenue event to its original ad | Record `MaxAdInfo.instanceId` at load or display. It is local to the current process and may be absent. |
| Identify a creative in MAX Ad Review | Enable Ad Review and read `MaxAdInfo.adReviewCreativeId` when available. |
| Check SDK, adapters and [consent](./consent.md) | `MaxSdkDiagnosticsPanel(consentConfiguration = consent)` with the startup consent configuration |
| Inspect events | `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` |
| Try a placement | Pass a list of `MaxDiagnosticPlacement` to `MaxDiagnosticsLab`. Controls require MAX test mode and permission to request ads. |

Keep panels in debug builds. They show whether a publisher ID is set, the number of segments and error codes. Placement names and load tags remain visible. Use non-personal labels and redact raw events before sharing them.

If a full-screen controller cannot open, check the [platform ID](./placements.md) and close any existing controller for that format and unit.

## Provide a custom manager

Supply a `MaxAdManager` through `LocalMaxAdSource` for Compose views and `rememberMaxAdManager()` in that subtree. Use `CompositionLocalProvider(LocalMaxAdSource provides MaxNoOpAds) { … }` for ad-free previews. Direct calls to `MaxAds` bypass this override.

Use `LocalMaxPlacements` for placement lookup, `LocalMaxAdRenderer` for embedded views and `MaxNativeFeedControls` for [feed sessions](./native-feeds.md).
