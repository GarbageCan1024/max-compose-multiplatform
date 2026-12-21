# Full-screen ads and preloading

After [initialization](./initialization.md), create one controller for each format and ad unit. Run the following steps from coroutines at the corresponding points in the [placement](./placements.md) lifecycle.

```kotlin
val rewarded = MaxAds.fullScreen(
    MaxFormat.Rewarded,
    reward,
    MaxPreloadPolicy(attempts = 2, reloadAfterDisplay = true),
    onEvent = { event ->
        if (event is MaxAdEvent.RewardEarned) grantReward(event.reward)
    },
)
rewarded.load()

// When the user chooses to watch the ad
if (rewarded.availability().isReady) {
    rewarded.show(MaxFullScreenShowOptions(placement = "reward-screen"))
}

// When the placement owner ends
rewarded.close()
```

Grant the reward once. This example uses `RewardEarned` to handle rewards that arrive after dismissal. The `show()` result can contain the same reward.

Use `MaxFormat.Interstitial` for interstitials and `MaxFormat.AppOpen` for [App Open](./app-open.md). With `MaxFormat.RewardedInterstitial`, supply a dismissible introduction and call `show()` only after the user accepts. The underlying unit is a MAX Rewarded ad.

## Preload policy

| Preload setting | Behavior |
| --- | --- |
| `attempts = 2` | One initial request and at most one retry for a temporary network error, internal error or timeout. |
| `reloadAfterDisplay = true` | Preloads after normal dismissal, then waits for another explicit show. Default is false. |
| Timeout | Default 30 seconds for the whole load sequence, including retries and backoff. |
| Retry backoff | Default first delay 2 seconds, multiplier 2, cap 30 seconds. No-fill, configuration and consent failures end the sequence. |
| `lifetime = null` | The default is one hour, or four hours for App Open. MAX may expire the ad sooner. |
| `cancelPreload()` | Clears cached ads and cancels queued requests. During presentation it prevents automatic refill. |

- Set a positive attempt count. With `MaxRetryBackoff`, delays must be positive and finite, the maximum delay must cover the first delay and the multiplier must be at least 1.
- Use `LoadFailed` for a final failure and [load telemetry](./diagnostics.md) for individual attempts.
- By default, reward and revenue callbacks stay associated with their original presentation for at least 30 seconds after dismissal, even when a new ad loads.
- To cache several ads, supply distinct ad units to `MaxAds.fullScreenPool`.
