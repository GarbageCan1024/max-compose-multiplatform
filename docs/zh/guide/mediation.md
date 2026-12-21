# 中介与发布商配置

## 启用广告网络

1. 选择与[原生 SDK 版本](./compatibility.md)兼容的 MAX 官方适配器。Google UMP 负责同意管理，展示 Google 广告还需安装 Google 适配器。
2. 在 Android 应用模块中添加适配器和所需广告网络依赖，并完成清单配置。
3. iOS 请按 [SPM 适配器版本与宿主配置](./ios.md#添加中介适配器)接入。Native 广告位使用 Google 网络时，还需配置 [Google Native 容器](./ios.md#google-中介的-native-广告)。
4. 在 MAX 后台启用该网络、配置凭据并关联广告位。[共享广告位](./placements.md)填写 MAX 广告位 ID。

初始化后，通过 `MaxAds.mediatedNetworks()`、`MaxAds.adapterStartup` 和 `MaxAds.showMediationDebugger()` 检查网络配置。可用 `MaxStartupOptions.adUnits` 指定当前平台需要初始化的广告位，该设置在 MAX 测试模式下不生效。需要在启动阶段执行额外操作时，可使用 `initializationHooks` 或 `suspendingInitializationHooks`。

## 发布商配置

请在应用[初始化](./initialization.md)时将用户标识与分群传给 `MaxAds.initialize`。初始化后可在协程里更新用户标识与静音设置。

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

运行时更改隐私设置或发布商 ID 会使广告缓存失效。通过 `MaxPlacement.networkExtras` 和 `localExtras` 传入适配器参数，使用 `MaxFullScreenShowOptions` 设置单次展示的 placement 和自定义数据。使用服务端激励回调时，在 MAX 后台配置回调地址并按需传入用户标识或自定义数据。Google 内容映射使用 `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`。
