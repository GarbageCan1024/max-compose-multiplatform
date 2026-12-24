# 广告位

为各平台使用的广告格式分别创建 MAX 广告位。用稳定且非空的业务标识 `id`（如 `"reward"`）在共享代码和回调中识别广告位。根据投放平台选择一种写法。

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

只需填写当前平台的广告位 ID。SDK 在加载前去除首尾空白，缺失或空白的 ID 无效。[全屏广告池](./full-screen.md)中的各广告位需使用不同的 ID。

可用 `placement` 设置 MAX 报表名称，用 `customData` 传递附加数据（UTF-8 编码后最多 8 KiB）。各网络的专用设置见[适配器参数](./mediation.md)。
