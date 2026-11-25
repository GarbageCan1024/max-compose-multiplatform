# Revenue, diagnostics and injection {#revenue-and-diagnostics}

```kotlin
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

`appScope` and reporting functions belong to the host. Paid events carry the native USD amount, micro-units, precision and MAX response information. An invalid price or empty precision produces no paid event. `addRevenueListener` is an alternative subscription; close it when finished. Native instance IDs correlate load/click/display/paid events. Waterfalls include network status, latency, adapter/SDK versions and errors. Test traffic may omit revenue or server-side reward callbacks.

Observe `MaxAds.loadTelemetry` for attempt IDs, tags, source and terminal outcomes. For developer UI, use `MaxSdkDiagnosticsPanel(manager = …, consentConfiguration = …)`, `MaxDiagnosticsPanel(rememberMaxDiagnosticsRecorder())`, or `MaxDiagnosticsLab`. Pass the same UMP configuration as startup and keep reset/debug actions out of production screens.

On Android, `MaxAdInfo.adReviewCreativeId` comes from MAX's asynchronous Ad Review listener. It remains null before the ID is generated; later event/info snapshots include it when available. Enable the native Ad Review integration in the host to receive these callbacks. Each ID stays associated with its native creative, including callbacks arriving after another ad loads.

Provide a `MaxAdManager` through `LocalMaxAdSource`; `rememberMaxAdManager()` and the Compose ad views use it. `LocalMaxPlacements` supplies placement lookup. `MaxNoOpAds` supports ad-free UI; `LocalMaxAdRenderer` lets a custom backend provide embedded views. The optional `MaxNativeFeedControls` port exposes session, inventory, reuse and memory controls. Missing capabilities are reported as unavailable rather than silently using the MAX singleton.
