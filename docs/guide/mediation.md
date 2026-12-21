# Mediation and publisher settings

## Enable an ad network

1. Select an official MAX adapter compatible with the [native SDK versions](./compatibility.md). Google UMP manages consent. Serving Google ads requires the Google adapter.
2. In Android, add the adapter and its required network dependencies to the app module and complete any manifest settings.
3. For iOS, follow the [SPM adapter versions and host setup](./ios.md#add-mediation-adapters), including the [Google Native container example](./ios.md#google-mediated-native-ads) when that network serves Native placements.
4. Enable the network in the MAX dashboard, configure its credentials and connect the ad units. Use the MAX ad unit ID in [shared placements](./placements.md).

After initialization, check `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `MaxAds.showMediationDebugger()`. To initialize selected ad units, pass `MaxStartupOptions.adUnits` for the current platform. Selective initialization is inactive in MAX test mode. For startup work, use `initializationHooks` or `suspendingInitializationHooks`.

## Publisher settings

Pass the user identifier and segments in your existing [initialization](./initialization.md) call. Update the identifier or mute setting from a coroutine after startup.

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

Changing privacy settings or the publisher ID invalidates cached ads. Use `MaxPlacement.networkExtras` and `localExtras` for adapter parameters. Set placement and custom data per impression with `MaxFullScreenShowOptions`. For server-side rewards, configure the endpoint in MAX and supply the corresponding user ID or custom data. For Google content mapping, use `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`.
