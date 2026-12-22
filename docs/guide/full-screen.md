# Full-screen ads and preloading

After [initialization](./initialization.md), create one controller for each format and ad unit. Run the following steps from coroutines at the corresponding points in the [placement](./placements.md) lifecycle.

```kotlin
val rewarded = MaxAds.fullScreen(
    MaxFormat.Rewarded,
    reward,
    MaxPreloadPolicy(attempts = 2, reloadAfterDisplay = true),
)
rewarded.load()

// When the user chooses to watch the ad
if (rewarded.availability().isReady) {
    val account = currentAccountId()
    val transaction = newRewardTransactionId()
    rewarded.show(MaxFullScreenShowOptions(placement = "reward-screen", customData = transaction)) { reward ->
        grantRewardOnce(account, transaction, reward)
    }
}

// When the placement owner ends
rewarded.close()
```

The host supplies `currentAccountId`, `newRewardTransactionId` and `grantRewardOnce` in this example. Apps without accounts can use a transaction ID alone and omit the publisher user ID. Capture the account and a unique transaction ID before each show so late rewards go to the original account. Pass only an opaque transaction ID in `customData`. Grant once per transaction. Avoid granting again from `RewardEarned` or the `show()` result. Reconcile valuable rewards with server-side callbacks.

Use `MaxFormat.Interstitial` for interstitials and `MaxFormat.AppOpen` for [App Open](./app-open.md). With `MaxFormat.RewardedInterstitial`, supply a dismissible introduction and call `show()` only after the user accepts. The underlying unit is a MAX Rewarded ad.

Call `close()` on a controller or pool in the owner’s `finally` block, even if the coroutine has already been cancelled. Calling `cancelPreload()` discards requests still waiting to run on the main thread. Cancelling one coroutine waiting for a shared load only detaches that waiter.

## Rewarded pool

Use a pool when a placement has multiple distinct MAX ad units on each supported platform. Use it in place of the single controller above. Each unit can have only one owner for its format.

```kotlin
val pool = MaxAds.fullScreenPool(
    format = MaxFormat.Rewarded,
    placement = reward,
    additionalUnits = listOf(MaxAdUnitIds(otherAndroidRewardId, otherIosRewardId)),
)
pool.preload()

// On each user request
if (pool.availability().isReady) {
    val account = currentAccountId()
    val transaction = newRewardTransactionId()
    pool.show(MaxFullScreenShowOptions(customData = transaction)) { earned ->
        grantRewardOnce(account, transaction, earned)
    }
}

// When the owner ends
pool.close()
```

The callback belongs to that call to `show`, even if a different unit shows next or rewards arrive out of order. Keep the grant handler independent of the screen. `Dismissed.reward` can be null when a reward arrives later. A failed presentation releases its driver without starting an automatic refill. See [iOS cancellation limits](./limitations.md) if a unit times out after cancellation.

## Preload policy

When a load replaces a ready creative with different `networkExtras` or `localExtras`, the old creative immediately becomes unavailable. Wait for `Ready` again and handle `Unavailable(NotReady)` if a show races the replacement. A load received during presentation leaves that presentation intact.

`pool.cancelPreload()` cancels the current batch, including requests still queued for individual units. Use a fresh `pool.preload()` call when you want to resume.

| Preload setting | Behavior |
| --- | --- |
| `attempts = 2` | One initial request and at most one retry for a temporary network error, internal error or timeout. |
| `reloadAfterDisplay = true` | Preloads after normal dismissal, then waits for another explicit show. Default is false. |
| Timeout | Default 30 seconds for the whole load sequence, including retries and backoff. |
| Retry backoff | Default first delay 2 seconds, multiplier 2, cap 30 seconds. No-fill, configuration and consent failures end the sequence. |
| `lifetime = null` | The default is one hour, or four hours for App Open. MAX may expire the ad sooner. |
| `cancelPreload()` | Clears cached ads and cancels queued requests. A new load from an `Idle` observer starts independently. During presentation it prevents automatic refill. |

- Set a positive attempt count. With `MaxRetryBackoff`, delays must be positive and finite, the maximum delay must cover the first delay and the multiplier must be at least 1.
- Use `LoadFailed` for a final failure and [load telemetry](./diagnostics.md) for individual attempts.
- For Rewarded ads, the SDK associates the creative with its presentation when it calls native `show`. A later expiration or replacement notification cannot redirect a reward or revenue event to the next presentation. Duplicate rewards and duplicate revenue events are each delivered at most once per presentation.
- The default late reward and revenue window is 30 seconds after dismissal. The longer of the outstanding `rewardCallbackGrace` and `paidCallbackGrace` values sets the deadline. Cancelling a refill, closing the controller or changing the publisher user ID preserves the previous presentation’s callbacks within that window. The SDK ignores events processed after the deadline, even if the main thread was blocked. Reconcile valuable rewards with server-side records.
- To cache several ads, supply distinct ad units to `MaxAds.fullScreenPool`.

## Presentation timeouts and recovery

A `show(timeout)` timeout ends the caller’s wait. Other full-screen requests return `Busy` while the ad remains active. If no terminal callback arrives within 120 seconds, the SDK checks MAX’s presentation state. Two checks two seconds apart must confirm the ad is no longer showing before the SDK releases the lock and reports `DisplayFailed(Timeout)`. Unknown state keeps the lock. A timeout alone never grants a reward or triggers a refill.
