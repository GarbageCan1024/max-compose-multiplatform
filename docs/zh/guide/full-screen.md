# 全屏广告与预加载

[初始化](./initialization.md)后，每种格式的每个广告位使用一个控制器。下例使用[广告位配置](./placements.md)中的 `reward`，请在相应的生命周期阶段从协程执行各段代码。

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

示例中的 `currentAccountId`、`newRewardTransactionId` 和 `grantRewardOnce` 由宿主提供。没有账号体系的应用可只按业务流水号发奖，无需设置发布商用户标识。每次展示前固定账号和唯一业务流水号。即使用户随后切换账号，迟到的奖励也应归属原账号。向 MAX 传递的 `customData` 使用不含个人信息的流水号。按流水号幂等发奖，避免再从 `RewardEarned` 或 `show()` 的返回值重复发放。涉及真实权益时，请结合服务端回调对账。

插屏使用 `MaxFormat.Interstitial`，[开屏](./app-open.md)使用 `MaxFormat.AppOpen`。选择 `MaxFormat.RewardedInterstitial` 时，宿主需提供可关闭的引导页，用户接受后再调用 `show()`。底层使用 MAX 激励广告位。

控制器或广告池的所有者退出时，请在 `finally` 中调用 `close()`，即使协程已取消也可释放资源。调用 `cancelPreload()` 会一并丢弃尚未进入主线程的排队请求。只取消某个等待共享加载的协程时，其他调用方仍能等待本次结果。

## 激励广告池

同一逻辑广告位在各支持平台都有多个不同的 MAX 广告位 ID 时，可改用广告池。每种格式的每个原生广告位只能由一个控制器持有，请避免和上方的单控制器示例同时使用相同 ID。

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

奖励回调只属于本次 `show`。即使下一次展示使用其他广告位，或两笔奖励逆序返回，仍能按各自的账号和流水发放。发奖逻辑应独立于页面生命周期。奖励迟到时，`Dismissed.reward` 可能为空。展示失败后，SDK 会释放本次展示资源，不会自动补载。取消后请求超时的情况见 [iOS 激励广告限制](./limitations.md)。

## 预加载策略

当 `networkExtras` 或 `localExtras` 改变，控制器接受替换加载后，旧广告立即退出就绪状态。请等待新的 `Ready`，并处理此时调用展示可能返回的 `Unavailable(NotReady)`。已开始的展示不会被新加载打断。

`pool.cancelPreload()` 会取消当前批次，包括尚未启动的各广告位请求。需要恢复时，重新调用 `pool.preload()`。

| 预加载配置 | 行为 |
| --- | --- |
| `attempts = 2` | 包含首次请求。遇到暂时性网络错误、内部错误或超时时，最多再试一次。 |
| `reloadAfterDisplay = true` | 正常关闭后预加载下一条，等待再次显式展示；默认关闭。 |
| 超时 | 默认整个加载序列 30 秒，包含重试和退避。 |
| 重试退避 | 默认首次 2 秒、倍率 2、上限 30 秒；无填充／配置／同意失败直接结束。 |
| `lifetime = null` | 沿用一小时有效期，App Open 为四小时；MAX 可能更早过期。 |
| `cancelPreload()` | 清除缓存并取消排队请求。在 `Idle` 通知中可发起独立的新加载。展示期间调用会阻止关闭后自动补载。 |

- 尝试次数必须为正整数。使用 `MaxRetryBackoff` 时，延迟必须为有限正值，最大延迟不小于首次延迟，倍率至少为 1。
- `LoadFailed` 表示最终加载失败。每次尝试的结果可从[加载诊断](./diagnostics.md)查看。
- 调用原生 `show` 时，SDK 会将激励广告素材与本次展示关联。之后收到的过期或替换通知不会把奖励和收入改派给下一次展示。每次展示的奖励和收入分别最多回调一次。
- 默认在广告关闭后为迟到的奖励和收入保留 30 秒。等待期限取尚未收到的 `rewardCallbackGrace` 与 `paidCallbackGrace` 的较大值。取消下一次预加载、关闭控制器或切换发布商用户 ID 不会提前释放上一次展示的回调。超过期限才处理的事件会被忽略，即使清理任务因主线程阻塞延迟执行。涉及真实权益时请结合服务端记录对账。
- 需要缓存多条广告时，将不同的广告位传给 `MaxAds.fullScreenPool`。

## 展示超时与恢复

`show(timeout)` 超时只结束调用方的等待。广告仍在展示时，其他全屏请求返回 `Busy`。若 120 秒后仍未收到结束回调，SDK 会检查 MAX 的展示状态。间隔 2 秒的两次检查都确认展示已结束，才释放展示锁并报告 `DisplayFailed(Timeout)`。无法确认时保留锁。超时不会触发发奖或自动补载。
