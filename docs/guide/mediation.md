# Mediation and publisher settings

## Enable an ad network

MAX CMP includes MAX and Google UMP. Your app adds the adapters for the networks you enable. To serve Google ads, install the Google adapter even if you already use UMP.

1. In the MAX dashboard, enable the network, enter its credentials and associate it with your MAX ad units.
2. Choose an adapter compatible with the [native SDK versions](./compatibility.md). On [Android](./android.md), add the adapter and required network dependencies to the app module and complete its manifest settings. On iOS, add the [adapter package](./ios.md#add-mediation-adapters) to the app target. For Google-mediated Native ads, also configure the [Google Native container](./ios.md#google-mediated-native-ads).
3. Use the **MAX ad unit ID** in each [shared placement](./placements.md). After initialization, call `MaxAds.showMediationDebugger()` in the foreground to check the integration. Use `MaxAds.mediatedNetworks()` and `MaxAds.adapterStartup` for in-app diagnostics.

To initialize selected ad units, set `MaxStartupOptions.adUnits` for the current platform. MAX ignores this selection in test mode.

## Publisher settings

**The publisher user ID is optional.** Apps without accounts can omit `publisher`. The default `userIdentifier` is `null`. If you need to associate events with a user, supply an opaque ID without personal details. Configure any audience segments at [initialization](./initialization.md).

```kotlin
val configuration = MaxConfiguration(
    sdkKey = sdkKey,
    publisher = MaxPublisherInfo(
        userIdentifier = publisherUserId,
        segments = mapOf(1 to listOf(10, 20)),
    ),
)
```

### Updating the optional ID and restoring privacy settings

After initialization, call `MaxAds.updatePublisherId(userId)` from a coroutine when the account changes. Pass `null` on sign-out. To update the ID and mute setting together, use the following helper.

```kotlin
suspend fun updateAdSettings(userId: String?, muted: Boolean): MaxRequestSettingsResult =
    MaxAds.updateRequestSettings(
        MaxRequestSettings(
            publisher = MaxPublisherIdUpdate(userId),
            muted = muted,
        ),
    )
```

Wait for the update to finish before requesting more ads. For a batch update, check for `MaxRequestSettingsResult.Applied`. Changing the user ID or privacy choices clears cached ads and queued preloads. Refresh any account-specific adapter parameters before loading again. Rewards and revenue from an ad already showing still belong to that presentation.

If you supply `MaxPrivacy`, use only choices the user has made. If an error names a missing setting, resubmit the current ID or actual privacy choices in `MaxConfiguration` before startup or `MaxAds.updateRequestSettings` after startup. Resume loading when `MaxAds.canRequestAds.value` is true.

### Adapter parameters

Use `MaxPlacement.networkExtras` and `localExtras` for network-specific parameters. For Google content mapping, call `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`. For server-side rewards, configure the callback URL in MAX. Use `MaxFullScreenShowOptions` to set the placement name and custom data for a single presentation.
