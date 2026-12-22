# 全屏广告与预加载

[初始化](./initialization.md)后，等到 `MaxAds.canRequestAds` 为 `true`，再为每种格式的每个广告位创建一个控制器。调用 `load()` 预加载，用 `availability().isReady` 判断是否可以开放广告入口，用户准备好后调用 `show()`。

以下示例使用[激励广告位](./placements.md)。在页面协程作用域中运行这个函数。每次用户主动选择观看广告时，应用向 `watchRequests` 发送一个唯一且不含个人信息的业务流水号。请使用不会重放历史请求的 Flow。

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

**每笔流水只发奖一次。** 在应用级服务中实现 `grantOnce`，按流水号去重。`show()` 返回时 `Dismissed.reward` 可能为空，奖励也可能在页面关闭后才到达。只从奖励回调发奖。若应用有账号体系，展示前将流水号与当时的账号关联。涉及真实权益时，请结合服务端回调对账。

插屏使用 `MaxFormat.Interstitial`。`MaxFormat.RewardedInterstitial` 使用 MAX 激励广告位，宿主需先展示可关闭的引导页，用户接受后再调用 `show()`。`MaxFormat.AppOpen` 见[开屏广告](./app-open.md)。

## 激励广告池

每个 MAX 广告位只能缓存一条广告。需要同时准备多条广告时，可将上例的控制器替换为广告池。当前平台的各广告位 ID 必须互不相同，且由该广告池独占。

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

`pool.availability().cachedAds` 返回就绪广告数量。每次 `show` 选择一个就绪广告位，并保留本次展示的奖励回调，即使奖励乱序到达也能对应到各自的流水号。

## 预加载策略

| 配置 | 默认值 | 行为 |
| --- | --- | --- |
| `attempts` | 2 | 包含首次请求。仅临时性错误会重试，无填充时结束加载。 |
| `loadTimeout` | 30 秒 | 整次加载的总时限，含重试和等待时间。 |
| `retryDelay` | 2 秒 | `MaxRetryBackoff` 默认将等待时间逐次翻倍，上限为 30 秒。 |
| `lifetime` | 按格式选择 | 开屏广告 4 小时，其他格式 1 小时。MAX 可能提前使广告过期。 |
| `reloadAfterDisplay` | `false` | 开启后，广告正常关闭时预加载下一条。每次展示仍需调用 `show()`。 |
| `rewardCallbackGrace`、`paidCallbackGrace` | 各 30 秒 | 广告关闭后，迟到的奖励和收入回调按仍待接收的回调中较长的时限处理。 |

调用控制器或广告池的 `cancelPreload()` 可清空缓存并取消待处理的加载。展示期间调用会阻止本次展示结束后的自动补载。需要恢复时，调用 `load()` 或 `pool.preload()`。另见 [iOS 激励广告限制](./limitations.md)。

变更 `MaxFullScreenRequest` 的 `networkExtras` 或 `localExtras` 会替换已缓存的广告，请重新等待 `Ready`。`LoadFailed` 表示最终加载失败，每次尝试的结果可在[诊断](./diagnostics.md)中查看。

## 展示超时与恢复

`show(timeout)` 限制调用方的等待时间。广告仍在展示时，其他展示请求会返回 `Busy`，请等待广告关闭后再展示下一条。超时或展示失败本身不会触发发奖或补载。展示失败后，可按需重新预加载。
