# Revenue, diagnostics and injection

## Revenue events

Collect `MaxAds.events` in an application scope. Supply the `appScope` coroutine scope and the `reportRevenue` and `recordAdEvent` functions from the host.

```kotlin
import dev.garbage.max.cmp.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

appScope.launch {
    MaxAds.events.collect { event ->
        when (event) {
            is MaxAdEvent.Paid -> reportRevenue(event.ad, event.value)
            else -> recordAdEvent(event)
        }
    }
}
```

A `Paid` event carries the USD amount, micro-units, precision and MAX response information. The SDK skips invalid prices and missing precision. You can also subscribe with `MaxAds.addRevenueListener` and close the subscription when finished. Use a single reporting path to avoid double counting.

## Investigate an ad request

- Observe `MaxAds.loadTelemetry` for attempt IDs, tags, request sources and outcomes. Check the waterfall for network status, latency, adapter versions and errors.
- Use the Native instance ID to correlate loading, clicks, display and revenue for one ad.
- On Android, enable MAX Ad Review to receive `MaxAdInfo.adReviewCreativeId`. The ID arrives asynchronously and appears in subsequent events for that creative.
- Use `MaxSdkDiagnosticsPanel`, `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` or `MaxDiagnosticsLab` on debug screens. Supply the same consent configuration used at startup. Keep reset actions out of production UI.

Test traffic may omit revenue and server-side reward callbacks. Check these on a device for each enabled network.

## Inject an ad manager

Provide a `MaxAdManager` through `LocalMaxAdSource`. Compose ad views and `rememberMaxAdManager()` use that manager. `LocalMaxPlacements` supplies placement lookup. Use `MaxNoOpAds` for ad-free UI or `LocalMaxAdRenderer` for custom embedded views. Managers implementing `MaxNativeFeedControls` can control feed sessions, inventory, reuse and memory. Unsupported operations report unavailable.
