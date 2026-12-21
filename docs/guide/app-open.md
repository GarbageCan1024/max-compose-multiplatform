# App Open

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
```

Start the coordinator in an app-level coroutine. Keep the coordinator and controller alive across background transitions until the presentation completes. The default foreground signal uses Android Activity lifecycle callbacks or iOS notifications. You can also supply a custom foreground flow.

- Approve each presentation in the host callback. Enable `showOnColdStart` to allow a cold-start ad.
- Use `setBlocked` during flows that must stay uninterrupted.
- Click suppression is off by default. With `setSkipAfterAdClick(true)`, an ad click while enabled skips one return from the background. Inspect `returnReports` for the placement, time away and decision.
- When the owner ends, call `coordinator.stop()` and `controller.close()`.
