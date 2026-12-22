# Revenue, diagnostics and injection

## Revenue events

Register `MaxAds.addRevenueListener` once from an application coroutine and retain the subscription. The callback runs on the main thread. Have the host’s `enqueueRevenue` queue work quickly and persist and upload it in the background.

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

Launch `collectRevenue` once in the reporting service’s scope. Cancellation during registration rolls back the subscription. Closing it from `finally` also works after the owner is cancelled.

`Paid` includes the USD amount, micro-units, precision and MAX response information. The SDK skips invalid prices and missing precision. Listeners only receive events while subscribed. Keep the subscription with the app’s reporting service to receive late revenue after navigation.

Use `MaxAds.events` and the controller’s `events` for diagnostics. Events can be lost without a subscriber or during sustained backpressure. Use one revenue reporting path to avoid double counting. For rewards, use the [per-show callback](./full-screen.md).

## Investigate an ad request

- Observe `MaxAds.loadTelemetry` for attempt IDs, tags, request sources and outcomes. Check the waterfall for network status, latency, adapter versions and errors.
- Use `MaxAdInfo.instanceId` to match load, display, click and revenue events for a full-screen, Banner or Native creative. When attributing revenue to a user, save the account associated with the ID at load or display time. A late `Paid` event can arrive after a change of account. Retain this mapping for the callback window and use a bounded cache. IDs are local to the app process. Handle a missing ID as unattributed revenue.
- On Android and iOS, enable MAX Ad Review to receive `MaxAdInfo.adReviewCreativeId`. The ID arrives asynchronously and appears in subsequent events for that creative.
- Use `MaxSdkDiagnosticsPanel`, `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())` or `MaxDiagnosticsLab` on debug screens. Supply the same consent configuration used at startup. Keep reset actions out of production UI. If `MaxDiagnosticsLab` reports an invalid full-screen placement, check the ad unit ID for the running platform. If the unit is already in use, close the existing controller before testing it again.

Test traffic may omit revenue and server-side reward callbacks. Check these on a device for each enabled network.

## Inject an ad manager

Provide a `MaxAdManager` through `LocalMaxAdSource`. Compose ad views and `rememberMaxAdManager()` use that manager. `LocalMaxPlacements` supplies placement lookup. Use `MaxNoOpAds` for ad-free UI or `LocalMaxAdRenderer` for custom embedded views. Managers implementing `MaxNativeFeedControls` can control feed sessions, inventory, reuse and memory. Unsupported operations report unavailable.
