# Full-screen ads and preloading {#full-screen-ads}

Call controller APIs from coroutines after initialization. Keep one controller per format/unit, preload in advance, and present at an appropriate host-controlled opportunity:

```kotlin
val rewarded = MaxAds.fullScreen(
    MaxFormat.Rewarded,
    reward,
    MaxPreloadPolicy(attempts = 2, reloadAfterDisplay = true),
    onEvent = { event ->
        if (event is MaxAdEvent.RewardEarned) grantReward(event.reward)
    },
)
rewarded.load() // Preload; retain this controller for the placement.

// Later, from a host-approved user action:
if (rewarded.availability().isReady) {
    rewarded.show(MaxFullScreenShowOptions(placement = "reward-screen"))
}

// When the placement owner ends:
rewarded.close()
```

`grantReward` is the host's reward action. Choose one reward-granting path: `RewardEarned` also handles late rewards, while the result of `show()` can contain the same reward. Do not grant from both. Interstitial and App Open use their respective `MaxFormat` values. For `MaxFormat.RewardedInterstitial`, the host presents a dismissible introduction and calls show only after acceptance; the native ad uses a MAX Rewarded unit.

| Preload setting | Behavior |
| --- | --- |
| `attempts = 2` | Initial request plus at most one retry for transient network/internal/timeout failures; not two cached ads. |
| `reloadAfterDisplay = true` | Preloads after normal dismissal, then waits for another explicit show. Default is false. |
| Timeout | Default 30 seconds for the whole load sequence, including retries and backoff. |
| Retry backoff | Default first delay 2 seconds, multiplier 2, cap 30 seconds. No-fill, configuration and consent failures end the sequence. |
| `lifetime = null` | Inherits one hour, or four hours for App Open; MAX may expire sooner. |
| `cancelPreload()` | Invalidates owned inventory and already queued requests; during presentation it suppresses refill. |

`MaxRetryBackoff` customizes delay growth. Attempts must be positive; delays must be positive and finite, with maximum delay at least the initial delay and multiplier at least 1. `LoadFailed` describes the final outcome; per-attempt failures are available in telemetry. Reward/revenue callbacks retain their original presentation owner for at least 30 seconds by default, independently of refill. Use `MaxAds.fullScreenPool` to combine distinct native units when a placement requires multiple cached ads.
