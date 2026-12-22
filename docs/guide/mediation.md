# Mediation and publisher settings

## Enable an ad network

1. Select an official MAX adapter compatible with the [native SDK versions](./compatibility.md). Google UMP manages consent. Serving Google ads requires the Google adapter.
2. In Android, add the adapter and its required network dependencies to the app module and complete any manifest settings.
3. For iOS, follow the [SPM adapter versions and host setup](./ios.md#add-mediation-adapters), including the [Google Native container example](./ios.md#google-mediated-native-ads) when that network serves Native placements.
4. Enable the network in the MAX dashboard, configure its credentials and connect the ad units. Use the MAX ad unit ID in [shared placements](./placements.md).

After initialization, check `MaxAds.mediatedNetworks()`, `MaxAds.adapterStartup` and `MaxAds.showMediationDebugger()`. To initialize selected ad units, pass `MaxStartupOptions.adUnits` for the current platform. Selective initialization is inactive in MAX test mode. For startup work, use `initializationHooks` or `suspendingInitializationHooks`.

## Publisher settings

The SDK works without a sign-in system. `MaxPublisherInfo.userIdentifier` defaults to `null`. If your app needs to associate events with a user, supply an opaque ID without personal details. You can set the ID and segments during [initialization](./initialization.md) and update the ID or mute setting from a coroutine after startup.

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

### Updating the optional ID and restoring privacy settings

Wait for `MaxAds.updatePublisherId(newId)` or a successful `MaxAds.updateRequestSettings(...)` before issuing new requests. Use `MaxPublisherIdUpdate(null)` to clear the ID on sign-out. Changing the ID or privacy choices invalidates cached ads and queued preloads. A presentation already in progress keeps its original reward and revenue callbacks. Rebuild account-specific adapter parameters before the next load.

The SDK serializes ID and privacy updates. After a successful ID change, observers of `MaxAds.adInventoryRevision` can read the new ID from `MaxAds.publisherInfo.value.userIdentifier` and request fresh inventory. If an error reports that the publisher ID could not be restored, submit the current ID again, even if `publisherInfo` still shows it. Use `null` if the user has signed out.

If a native write or startup fails, the SDK tries to restore the prior settings. MAX can report an unset privacy flag but cannot clear a written flag back to unset. When a value cannot be restored, the SDK pauses ad requests in the current process. Use the current user’s actual choices for the fields named in the error. Before startup, pass them in `MaxConfiguration.privacy` and retry initialization. After startup, resend them with `MaxAds.updateRequestSettings(MaxRequestSettings(privacy = choices))`. Check for `MaxRequestSettingsResult.Applied` and wait for `MaxAds.canRequestAds` before loading.

### Adapter parameters

Use `MaxPlacement.networkExtras` and `localExtras` for adapter parameters. Set placement and custom data per impression with `MaxFullScreenShowOptions`. For server-side rewards, configure the endpoint in MAX and supply the corresponding user ID or custom data. For Google content mapping, use `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`.
