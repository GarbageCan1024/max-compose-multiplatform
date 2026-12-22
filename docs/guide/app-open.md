# App Open

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
```

Start the coordinator in an app-level coroutine. Keep the coordinator and controller alive across background transitions until the presentation completes. The default foreground signal uses Android Activity lifecycle callbacks or iOS notifications. If you supply a custom foreground flow, the coordinator stops watching for ad request permission changes when that flow completes.

- Approve each presentation in the host callback. Enable `showOnColdStart` to allow a cold-start ad.
- With the default `preloadOnStart = true`, the coordinator refills an empty foreground cache when a privacy form closes and ad requests are allowed again. Refilling alone never opens an ad or repeats a cold start.
- Use `setBlocked` during flows that must stay uninterrupted.
- With `reloadOnReturn = true`, a normal dismissal can refill the cache. Calling `cancelPreload()` during that presentation suppresses this refill. A display failure or presentation timeout also skips it. You can explicitly preload later. If the built-in controller also enables `reloadAfterDisplay`, only one refill runs, preserving the current request’s adapter parameters.
- When injecting a controller, supply a live `requestPermission` and `anotherAdShowing` in `MaxAppOpenEnvironment`. Manual cold start checks both before loading and again before showing. Call `showAtColdStart` only once permission is granted, as it consumes the cold-start opportunity.
- Click suppression is off by default. With `setSkipAfterAdClick(true)`, an ad click while enabled skips one return from the background. Inspect `returnReports` for the placement, time away and decision.
- Cancelling `start()` before it returns leaves no active observer from that call. With the built-in controller, cancelling the coroutine waiting for `evaluateReturn` leaves a visible ad in progress. Its cooldown starts on native dismissal. A failed display does not start a cooldown.
- Call `coordinator.stop()` and `controller.close()` in `finally` when the owner ends, even after cancellation.
