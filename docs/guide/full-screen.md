# Full-screen ads and preloading

After [initialization](./initialization.md), wait for `MaxAds.canRequestAds` to be true. Open one controller per format and ad unit. Use `load()` to preload, check `availability().isReady` before offering the ad and call `show()` when the user is ready.

For a [Rewarded placement](./placements.md), run this function in the screen’s coroutine scope. The app emits a unique, opaque transaction ID to `watchRequests` each time the user chooses to watch. Use a flow that does not replay previous requests.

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

**Grant each reward once.** Keep `grantOnce` in an app-level service and deduplicate by transaction ID. A reward may arrive after `show()` returns with `Dismissed.reward == null` or the screen closes. Use the callback as the single grant path. If your app has accounts, associate the transaction with the account before showing. Reconcile valuable rewards with server-side callbacks.

For interstitials use `MaxFormat.Interstitial`. For `MaxFormat.RewardedInterstitial`, use a MAX Rewarded unit and show a dismissible introduction. Call `show()` only if the user accepts. For `MaxFormat.AppOpen`, see [App Open](./app-open.md).

## Rewarded pool

MAX caches one ad per unit. For several ready ads, replace the controller in the example with a pool. Supply distinct IDs on the current platform and reserve those units for this pool.

```kotlin
val pool = MaxAds.fullScreenPool(
    format = MaxFormat.Rewarded,
    placement = reward,
    additionalUnits = listOf(MaxAdUnitIds(otherAndroidRewardId, otherIosRewardId)),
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

`pool.availability().cachedAds` gives the ready count. Each `show` selects a ready unit and keeps its own reward callback, even when rewards arrive out of order.

## Preload policy

| Setting | Default | Behavior |
| --- | --- | --- |
| `attempts` | 2 | The initial request counts. Only transient failures are retried. No fill ends the load. |
| `loadTimeout` | 30 seconds | Total time for the load, including retries and delays. |
| `retryDelay` | 2 seconds | `MaxRetryBackoff` doubles the delay up to 30 seconds. |
| `lifetime` | Format default | 4 hours for App Open, 1 hour for other formats. MAX can expire an ad earlier. |
| `reloadAfterDisplay` | `false` | Enable to preload after dismissal. Each presentation still needs a new `show()`. |
| `rewardCallbackGrace`, `paidCallbackGrace` | 30 seconds each | After dismissal, the longer pending window applies to late rewards and revenue. |

Use `cancelPreload()` on the controller or pool to clear cached ads and cancel pending loads. During presentation it prevents the next automatic refill. To resume, call `load()` or `pool.preload()`. See [iOS Rewarded limits](./limitations.md).

Changing `networkExtras` or `localExtras` in `MaxFullScreenRequest` replaces the cached ad. Wait for `Ready` again. `LoadFailed` reports the final failure. See [diagnostics](./diagnostics.md) for individual attempts.

## Presentation timeouts and recovery

`show(timeout)` limits how long the caller waits. A running ad still blocks other presentations with `Busy`. Wait for dismissal before showing another ad. A timeout or display failure alone never grants a reward or triggers a refill. After a failure, preload again when appropriate.
