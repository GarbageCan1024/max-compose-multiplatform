# 中介与发布商配置

## 启用广告网络

MAX CMP 提供 MAX 和 Google UMP。宿主应用按需添加所选广告网络的中介适配器。即使已经使用 UMP，展示 Google 广告仍需接入 Google 适配器。

1. 在 MAX 后台启用广告网络，填写凭据并关联 MAX 广告位。
2. 选择与[原生 SDK 版本](./compatibility.md)兼容的适配器。[Android](./android.md) 在应用模块添加适配器和所需的广告网络依赖，并完成清单配置。iOS 将[适配器包](./ios.md#添加中介适配器)添加到应用 target。通过 Google 展示 Native 广告时，还需配置 [Google Native 容器](./ios.md#google-中介的-native-广告)。
3. 在[共享广告位](./placements.md)中填写 **MAX 广告位 ID**。初始化后，在前台调用 `MaxAds.showMediationDebugger()` 检查接入情况。也可通过 `MaxAds.mediatedNetworks()` 和 `MaxAds.adapterStartup` 查看网络与适配器启动状态。

如需仅初始化部分广告位，通过 `MaxStartupOptions.adUnits` 指定当前平台的广告位。此设置在 MAX 测试模式下不生效。

## 发布商配置

**发布商用户标识可选。** 没有登录系统的应用可省略 `publisher`，`userIdentifier` 默认为 `null`。如需将广告事件与用户关联，请使用不含个人信息的业务标识。用户分群可在[初始化](./initialization.md)时一并配置。

```kotlin
val configuration = MaxConfiguration(
    sdkKey = sdkKey,
    publisher = MaxPublisherInfo(
        userIdentifier = publisherUserId,
        segments = mapOf(1 to listOf(10, 20)),
    ),
)
```

### 更新可选标识与恢复隐私设置

初始化后，账号变化时在协程中调用 `MaxAds.updatePublisherId(userId)`，退出登录时传入 `null`。如需同时更新标识和静音设置，可使用以下函数。

```kotlin
suspend fun updateAdSettings(userId: String?, muted: Boolean): MaxRequestSettingsResult =
    MaxAds.updateRequestSettings(
        MaxRequestSettings(
            publisher = MaxPublisherIdUpdate(userId),
            muted = muted,
        ),
    )
```

请等待更新完成后再请求广告。批量更新时，确认返回 `MaxRequestSettingsResult.Applied`。更改用户标识或隐私选择会清除缓存广告并取消排队的预加载。重新加载前，请更新与账号相关的适配器参数。正在展示的广告仍沿用本次展示的奖励和收入回调。

如需传入 `MaxPrivacy`，请仅使用用户实际做出的选择。若错误提示需要补充某个字段，请重新提交当前用户标识或真实的隐私选择。初始化前通过 `MaxConfiguration` 设置，初始化后调用 `MaxAds.updateRequestSettings`。等 `MaxAds.canRequestAds.value` 为 `true` 后再加载。

### 适配器参数

通过 `MaxPlacement.networkExtras` 和 `localExtras` 传入广告网络的专属参数。Google 内容映射使用 `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`。使用服务端激励回调时，请在 MAX 后台配置回调地址。单次展示的广告位名称和自定义数据可通过 `MaxFullScreenShowOptions` 设置。
