# Mediation and publisher settings {#mediation-and-publisher-settings}

The consuming app installs the official adapter and network SDK for each enabled ad source, enables it in the MAX dashboard, and provides its app metadata and credentials. Match adapter versions to the pinned native MAX version. This wrapper does not bundle third-party network adapters. Google UMP is a consent SDK, not the Google ad-network adapter.

Use `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `showMediationDebugger()` to inspect installed adapters. `MaxStartupOptions.adUnits` enables selective initialization for the current platform; MAX test mode leaves selective initialization inactive. Initialization hooks provide synchronous (`initializationHooks`) or suspending (`suspendingInitializationHooks`) preparation.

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

Set segments at initialization. Runtime privacy/publisher-ID changes invalidate wrapper inventory. Pass adapter parameters in `MaxPlacement.networkExtras` / `localExtras`, and per-presentation placement/custom data through `MaxFullScreenShowOptions`. For rewarded server callbacks, configure the endpoint in MAX and supply publisher ID/custom data as appropriate. `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)` encodes Google adapter content mapping.

For iOS, follow the [SPM adapter versions and host setup](./ios#add-mediation-adapters), including the [Google Native container example](./ios#google-mediated-native-ads) when that network serves Native placements.
