# Mediation and publisher settings

## Enable an ad network

Add an adapter for each network your app uses. Google UMP handles consent. Serving Google ads also requires the Google adapter.

1. In the MAX dashboard, enable the network, enter its credentials and associate it with your MAX ad units.
2. Choose an adapter compatible with the [native SDK versions](./compatibility.md).
   - [Android](./android.md) — Add the adapter and required network dependencies to the app module and complete its manifest settings.
   - [iOS](./ios.md#add-mediation-adapters) — Link the adapter package to the app target. For Google-mediated Native ads, also configure the [Google Native container](./ios.md#google-mediated-native-ads).
3. Use the **MAX ad unit ID** in each [shared placement](./placements.md). To initialize only selected units, pass their `MaxAdUnitIds` in `MaxStartupOptions.adUnits`. MAX ignores this selection in test mode.
4. After initialization, call `MaxAds.showMediationDebugger()` from a foreground coroutine. Use `MaxAds.mediatedNetworks()` and `MaxAds.adapterStartup` for in-app diagnostics.

## Publisher settings

`publisher` is optional. Set audience segments at [initialization](./initialization.md). To associate events with a user, pass an opaque ID without personal details. Otherwise leave `userIdentifier` at its default of `null`.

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

Changing the user ID or privacy choices clears cached ads and queued preloads. Rewards and revenue from an ad already showing still belong to that presentation.

- Before loading again, wait for the update to finish, refresh any account-specific adapter parameters and check `MaxAds.canRequestAds.value`. For batch updates, also check for `MaxRequestSettingsResult.Applied`.
- If a setting is missing, supply the current ID or the user’s actual privacy choices in `MaxConfiguration` before startup or `MaxAds.updateRequestSettings` after startup. Leave unspecified `MaxPrivacy` flags at `null`.

### Adapter parameters

Use `MaxPlacement.networkExtras` and `localExtras` for network-specific parameters. For Google content mapping, call `placement.withGoogleContentMapping(contentUrl, neighboringContentUrls)`. For server-side rewards, configure the callback URL in MAX. Use `MaxFullScreenShowOptions` to set the placement name and custom data for a single presentation.
