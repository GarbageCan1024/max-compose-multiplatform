# 全屏广告与预加载 {#full-screen-ads}

初始化后从协程调用控制器 API。每个格式／广告位保留一个控制器，提前加载，在宿主允许的时机展示：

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

`grantReward` 是宿主奖励发放操作。奖励只选择一条发放路径：`RewardEarned` 也能接收迟到奖励，而 `show()` 返回值可能包含同一奖励，不能两处重复发放。插屏和 App Open 使用各自的 `MaxFormat`；`MaxFormat.RewardedInterstitial` 需由宿主先展示可关闭的介绍页，在用户接受后再调用 show，原生广告使用 MAX Rewarded 广告位。

| 预加载配置 | 行为 |
| --- | --- |
| `attempts = 2` | 首次请求加最多一次网络／内部错误／超时重试，并非缓存两条广告。 |
| `reloadAfterDisplay = true` | 正常关闭后预加载下一条，等待再次显式展示；默认关闭。 |
| 超时 | 默认整个加载序列 30 秒，包含重试和退避。 |
| 重试退避 | 默认首次 2 秒、倍率 2、上限 30 秒；无填充／配置／同意失败直接结束。 |
| `lifetime = null` | 沿用一小时有效期，App Open 为四小时；MAX 可能更早过期。 |
| `cancelPreload()` | 使所拥有库存和已排队请求失效；展示期间调用会阻止补载。 |

通过 `MaxRetryBackoff` 调整退避。尝试次数必须为正，延迟必须有限且为正，最大延迟不小于首次延迟，倍率至少为 1。`LoadFailed` 表示最终结果，每次尝试的失败可从遥测观察。奖励／收入回调默认至少保留原展示所有者 30 秒，不受补载影响。需要多条缓存时，可通过 `MaxAds.fullScreenPool` 组合不同原生广告位。
