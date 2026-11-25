# App Open {#app-open}

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
// When the host no longer owns this coordinator:
// coordinator.stop()
// controller.close()
```

Create and start it from a coroutine; retain the coordinator/controller in a scope that survives background transitions. The default signal observes the installed Android activity lifecycle or iOS notifications; an overload accepts a custom foreground flow. The host callback must approve each presentation. Cold-start display is opt-in.

Use `setBlocked` during uninterrupted flows. Click suppression defaults to off; `setSkipAfterAdClick(true)` remembers enabled-period clicks for one real foreground return. `returnReports` includes placement, time away and decision. A presentation still settles correctly if the app backgrounds before dismissal. Stop the observer and close its controller when the owner ends.
