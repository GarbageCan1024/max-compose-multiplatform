# Banner {#banner}

```kotlin
MaxBanner(
    placement = homeBanner,
    size = MaxBannerSize.AnchoredAdaptive,
    visible = homeIsVisible,
    refreshKey = manualRefreshCount,
)
```

Use `Standard`, `MediumRectangle`, `AnchoredAdaptive` or `InlineAdaptive`. Compose measures available width and owns the view/controller lifecycle. Native automatic refresh runs only while the host is resumed and at least half the banner is visible. Set `visible = false` for navigation or overlays that hide it.

Increment `refreshKey` to request a manual refresh. UI refreshes queue through active loads and hidden periods. For a host timer, use `refreshInterval` between 30 and 120 seconds. `MaxBannerConfiguration` exposes attempts, total load timeout, retry backoff and telemetry tags. A failed refresh preserves the displayed creative; a timed-out native view is retired and replaced when eligible. Controller `refresh()` is an explicit preload operation and may run while hidden; `enqueueRefresh()` waits for visibility.

For platform-view interop within a KMP app, use `openMaxBannerController`, observe `views` for replacements, and close the controller when its owner ends.
