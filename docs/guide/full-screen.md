# Full-screen ads and preloading

After [initialization](./initialization.md), wait for `MaxAds.canRequestAds.value` to be true. Open one controller per format and ad unit. Call `load()` to preload and use `availability().isReady` to enable the ad entry point.

Run this [Rewarded placement](./placements.md) example in the screen’s coroutine scope. Each time the user chooses to watch, send a unique, opaque transaction ID to `watchRequests`. Use a flow with no replay.

```kotlin
import dev.garbage.max.cmp.*
import kotlinx.coroutines.flow.Flow

suspend fun runRewarded(
    reward: MaxPlacement,
    watchRequests: Flow<String>,
    grantOnce: (String, MaxReward) -> Unit,
    onUnavailable: (MaxAdError) -> Unit,
) {
    val ad = MaxAds.fullScreen(
        MaxFormat.Rewarded,
        reward,
        MaxPreloadPolicy(attempts = 2, reloadAfterDisplay = true),
    )
    try {
        val load = ad.load()
        if (load is MaxLoadState.Failed) onUnavailable(load.error)
        if (load !is MaxLoadState.Ready) return

        watchRequests.collect { transaction ->
            val options = MaxFullScreenShowOptions(customData = transaction)
            val result = ad.show(options) { earned -> grantOnce(transaction, earned) }
            if (result is MaxShowResult.Unavailable) onUnavailable(result.error)
        }
    } finally {
        ad.close()
    }
}
```

**Grant rewards only from the callback.** A reward may arrive after `show()` returns with `Dismissed.reward == null` or the screen closes. Implement `grantOnce` in an app-level service and deduplicate by transaction ID. Link each transaction to its recipient before showing and reconcile valuable rewards with server-side callbacks.

For interstitials use `MaxFormat.Interstitial`. For `MaxFormat.RewardedInterstitial`, use a MAX Rewarded unit and show a dismissible introduction. Call `show()` only if the user accepts. For `MaxFormat.AppOpen`, see [App Open](./app-open.md).

## Rewarded pool

Each MAX unit holds one ad. To cache several, add `additionalUnits: List<MaxAdUnitIds>` to `runRewarded` and use the following function body. Reserve distinct Rewarded units for the pool.

```kotlin
val pool = MaxAds.fullScreenPool(
    MaxFormat.Rewarded, reward, additionalUnits,
    policy = MaxPreloadPolicy(reloadAfterDisplay = true),
)
try {
    pool.preload()
    watchRequests.collect { transaction ->
        val options = MaxFullScreenShowOptions(customData = transaction)
        val result = pool.show(options) { earned -> grantOnce(transaction, earned) }
        if (result is MaxShowResult.Unavailable) onUnavailable(result.error)
    }
} finally {
    pool.close()
}
```

`pool.availability().cachedAds` gives the ready count. Each `show` selects the first ready unit and keeps the reward callback for that transaction.

## Preload policy

| Setting | Default | Behavior |
| --- | --- | --- |
| `attempts` | 2 | Includes the first request. Set to 1 to disable retries. Only transient failures are retried. No fill ends the load. |
| `loadTimeout` | 30 seconds | Total time for the load, including retries and delays. |
| `retryDelay` | 2 seconds | `MaxRetryBackoff` doubles the delay up to 30 seconds. |
| `lifetime` | Format default | 4 hours for App Open, 1 hour for other formats. MAX can expire an ad earlier. |
| `reloadAfterDisplay` | `false` | Enable to preload after dismissal. Each presentation still needs a new `show()`. |
| `rewardCallbackGrace`, `paidCallbackGrace` | 30 seconds each | After dismissal, the longer pending window applies to late rewards and revenue. |

Use `cancelPreload()` on the controller or pool to clear cached ads and cancel pending loads. During presentation it prevents the next automatic refill. To resume, call `load()` or `pool.preload()`. See [iOS Rewarded limits](./limitations.md).

Changing `networkExtras` or `localExtras` in `MaxFullScreenRequest` replaces the cached ad. Wait for `Ready` again. `LoadFailed` reports the final failure. See [diagnostics](./diagnostics.md) for individual attempts.

## Presentation timeouts and recovery

`show(timeout)` only limits the caller’s wait. An active ad still blocks other presentations with `Busy`. For Rewarded ads, use the callback overload shown above. A timeout or display failure alone never grants a reward or triggers a refill. After a display failure, call `load()` or `pool.preload()` when appropriate.
