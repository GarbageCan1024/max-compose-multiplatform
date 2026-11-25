# 中介与发布商配置 {#mediation-and-publisher-settings}

消费应用为每个启用的广告源安装官方适配器和网络 SDK，在 MAX 后台启用网络，并配置所需应用元数据与凭据。适配器版本应匹配固定的原生 MAX 版本。本封装不捆绑第三方广告网络适配器；Google UMP 是同意管理 SDK，不是 Google 广告网络适配器。

通过 `MaxAds.mediatedNetworks()`、`MaxAds.adapterStartup` 和 `showMediationDebugger()` 检查已安装适配器。`MaxStartupOptions.adUnits` 支持当前平台选择性初始化，MAX 测试模式下该选择不生效。初始化钩子支持同步准备（`initializationHooks`）和挂起准备（`suspendingInitializationHooks`）。

```kotlin
val publisherConfiguration = MaxConfiguration(
    sdkKey = hostSdkKey,
    publisher = MaxPublisherInfo(
        userIdentifier = publisherUserId,
        segments = mapOf(1 to listOf(10, 20)),
    ),
)
// After initialization, from a coroutine:
MaxAds.updateRequestSettings(
    MaxRequestSettings(publisher = MaxPublisherIdUpdate(updatedUserId), muted = true),
)
```

分群在初始化时设置，运行时隐私／发布商 ID 变更会使封装库存失效。适配器参数通过 `MaxPlacement.networkExtras`／`localExtras` 传入，单次展示的 placement／自定义数据通过 `MaxFullScreenShowOptions` 传入。激励服务端回调需在 MAX 配置端点，并按需提供发布商 ID／自定义数据。Google 内容映射可使用 `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`。

iOS 请按 [SPM 适配器版本与宿主配置](./ios#add-mediation-adapters)接入；Native 广告位使用 Google 网络时，还需配置 [Google Native 容器](./ios#google-mediated-native-ads)。
