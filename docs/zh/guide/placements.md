# 广告位 {#placements}

为每个原生格式／平台创建 MAX 广告位，并为逻辑广告位设置稳定 ID：

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

只需填写实际接入平台的广告位 ID，在使用该平台时校验。双端位置参数和具名参数写法均可使用。当前平台缺少 ID 会在原生请求前失败，不会回退到另一端。逻辑 `id` 与可选的 MAX `placement` 字符串、`customData` 分别配置。
