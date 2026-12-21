# 全屏广告与预加载

[初始化](./initialization.md)后，每种格式的每个广告位使用一个控制器。下例使用[广告位配置](./placements.md)中的 `reward`，请在相应的生命周期阶段从协程执行各段代码。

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

奖励只发放一次。示例通过 `RewardEarned` 调用宿主的 `grantReward`，支持广告关闭后才到达的奖励。`show()` 的返回值可能包含同一奖励，请避免重复发放。

插屏使用 `MaxFormat.Interstitial`，[开屏](./app-open.md)使用 `MaxFormat.AppOpen`。选择 `MaxFormat.RewardedInterstitial` 时，宿主需提供可关闭的引导页，用户接受后再调用 `show()`。底层使用 MAX 激励广告位。

## 预加载策略

| 预加载配置 | 行为 |
| --- | --- |
| `attempts = 2` | 包含首次请求。遇到暂时性网络错误、内部错误或超时时，最多再试一次。 |
| `reloadAfterDisplay = true` | 正常关闭后预加载下一条，等待再次显式展示；默认关闭。 |
| 超时 | 默认整个加载序列 30 秒，包含重试和退避。 |
| 重试退避 | 默认首次 2 秒、倍率 2、上限 30 秒；无填充／配置／同意失败直接结束。 |
| `lifetime = null` | 沿用一小时有效期，App Open 为四小时；MAX 可能更早过期。 |
| `cancelPreload()` | 清除缓存并取消排队请求。展示期间调用会阻止关闭后自动补载。 |

- 尝试次数必须为正整数。使用 `MaxRetryBackoff` 时，延迟必须为有限正值，最大延迟不小于首次延迟，倍率至少为 1。
- `LoadFailed` 表示最终加载失败。每次尝试的结果可从[加载诊断](./diagnostics.md)查看。
- 默认在关闭后至少保留 30 秒的奖励与收入回调。即使加载了新广告，回调仍归属于原来的展示。
- 需要缓存多条广告时，将不同的广告位传给 `MaxAds.fullScreenPool`。
