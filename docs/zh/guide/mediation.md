# 中介与发布商配置

## 启用广告网络

1. 选择与[原生 SDK 版本](./compatibility.md)兼容的 MAX 官方适配器。Google UMP 负责同意管理，展示 Google 广告还需安装 Google 适配器。
2. 在 Android 应用模块中添加适配器和所需广告网络依赖，并完成清单配置。
3. iOS 请按 [SPM 适配器版本与宿主配置](./ios.md#添加中介适配器)接入。Native 广告位使用 Google 网络时，还需配置 [Google Native 容器](./ios.md#google-中介的-native-广告)。
4. 在 MAX 后台启用该网络、配置凭据并关联广告位。[共享广告位](./placements.md)填写 MAX 广告位 ID。

初始化后，通过 `MaxAds.mediatedNetworks()`、`MaxAds.adapterStartup` 和 `MaxAds.showMediationDebugger()` 检查网络配置。可用 `MaxStartupOptions.adUnits` 指定当前平台需要初始化的广告位，该设置在 MAX 测试模式下不生效。需要在启动阶段执行额外操作时，可使用 `initializationHooks` 或 `suspendingInitializationHooks`。

## 发布商配置

接入广告无需登录系统。`MaxPublisherInfo.userIdentifier` 默认为 `null`。宿主如需按用户关联事件，可提供不含个人信息的业务标识。可在[初始化](./initialization.md)时传入标识与分群，之后在协程中更新标识与静音设置。

```kotlin
val publisherConfiguration = MaxConfiguration(
    sdkKey = hostSdkKey,
    publisher = MaxPublisherInfo(
        userIdentifier = publisherUserId,
        segments = mapOf(1 to listOf(10, 20)),
    ),
)
MaxAds.initialize(publisherConfiguration)

// After initialization, from a coroutine
MaxAds.updateRequestSettings(
    MaxRequestSettings(publisher = MaxPublisherIdUpdate(updatedUserId), muted = true),
)
```

### 更新可选标识与恢复隐私设置

请等待 `MaxAds.updatePublisherId(newId)` 返回或 `MaxAds.updateRequestSettings(...)` 成功后再请求广告。退出登录时可用 `MaxPublisherIdUpdate(null)` 清除标识。更新用户标识或隐私选择会让缓存及排队的预加载失效。正在展示的广告仍保留原有奖励及收入回调。下一次加载前，请重新设置与账号相关的适配器参数。

SDK 会按顺序处理标识与隐私更新。标识更新成功后，监听 `MaxAds.adInventoryRevision` 的宿主可从 `MaxAds.publisherInfo.value.userIdentifier` 读取新值并重新请求广告。若错误提示无法恢复发布商用户 ID，即使 `publisherInfo` 仍显示当前 ID，也请重新提交一次。用户已退出登录时传入 `null`。

原生写入或初始化失败时，SDK 会尝试恢复原设置。MAX 能查询隐私字段是否设置过，但不能将已写入的字段清回未设置。若无法恢复，SDK 会暂停当前进程中的广告请求。请根据错误提示，用当前用户的真实选择补齐指定字段。初始化前通过 `MaxConfiguration.privacy` 传入并重试。初始化后使用 `MaxAds.updateRequestSettings(MaxRequestSettings(privacy = choices))` 重新提交，确认返回 `MaxRequestSettingsResult.Applied` 且 `MaxAds.canRequestAds` 恢复为 `true` 后再加载。

### 适配器参数

通过 `MaxPlacement.networkExtras` 和 `localExtras` 传入适配器参数，使用 `MaxFullScreenShowOptions` 设置单次展示的 placement 和自定义数据。使用服务端激励回调时，在 MAX 后台配置回调地址并按需传入用户标识或自定义数据。Google 内容映射使用 `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`。
