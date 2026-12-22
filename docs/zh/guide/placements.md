# 广告位

按平台和广告格式分别创建 MAX 广告位，给每个逻辑广告位设置稳定的 ID。

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

同一广告位按需选择上面的一种写法。SDK 在发起原生请求前校验当前平台的 ID。仅填写另一平台的 ID 时，请求会失败。

SDK 会去除当前平台广告位 ID 的首尾空白。空白 ID 无效。只有首尾空白不同的两个 ID 会被视为同一个广告位，不能同时加入同一广告池。

`id` 是应用内稳定的逻辑标识，`placement` 是可选的 MAX 报表名称，`customData` 用于传递给 MAX 的附加数据。
