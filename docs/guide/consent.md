# Consent and UMP testing

For Google UMP, configure a privacy message for the Google application ID declared in the [Android manifest](./android.md) or [iOS Info.plist](./ios.md). Choose one flow with `MaxConsentConfiguration.mode` at [initialization](./initialization.md).

| Mode | Behavior |
| --- | --- |
| `GatherBeforeInitialize` (default) | Update UMP, show a form if required and start MAX when UMP allows ad requests. |
| `InitializeIfAlreadyAllowed` | Update UMP without showing a form. Start MAX only if requests are already allowed. |
| `AppManaged` | The host handles consent before initialization or uses the [MAX-managed flow](#let-max-manage-consent). The SDK skips its direct UMP check. |

To start from valid stored permission, set `MaxStartupOptions.startFromStoredConsent = true`. This requires the UMP update to have started and ATT to be resolved on iOS. Refreshed permission still applies. Skip MAX initialization and ad requests for children.

## Privacy settings

When `MaxAds.privacyOptionsAvailable.value` is true, offer a privacy action that calls `MaxAds.showPrivacyOptions()` in the foreground. Keep the presenter available until the form closes.

Opening the form pauses requests and clears cached ads. Use `MaxAds.consent` for UMP status and wait for `MaxAds.canRequestAds.value` to be true before reloading.

## Test the UMP form

1. On a physical device, call `MaxAds.refreshConsent(present = false)` in the foreground. Copy the hashed ID from [Logcat](https://developers.google.com/admob/android/privacy#testing) (`addTestDeviceHashedId`) or [Xcode](https://developers.google.com/admob/ios/privacy#testing) (`UMPDebugSettings.testDeviceIdentifiers`).
2. Supply `umpTestDeviceHashedIds: List<String>` (empty for emulators and simulators) and `isDebug` from Android `BuildConfig.DEBUG` or Swift `#if DEBUG`.
3. Pass `consent` below to `MaxConfiguration`. On test devices, choose `Eea`, `NotEea` or `RegulatedUsState`. The configured privacy message determines whether a form appears.

```kotlin
val consent = MaxConsentConfiguration(
    expectedGoogleAppId = googleAppId,
    testDeviceHashedIds = if (isDebug) umpTestDeviceHashedIds else emptyList(),
    debugGeography = if (isDebug) MaxConsentDebugGeography.Eea
                     else MaxConsentDebugGeography.Default,
)
```

To retest UMP without reinstalling, wait for the open form to close and run this in a foreground coroutine. Check `state.error` and `state.canRequestAds`. Restart the process to retest MAX startup.

```kotlin
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val state = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

## Test MAX ad delivery

Use your MAX SDK key and [ad unit IDs](./placements.md). Supply Android GAIDs or iOS IDFAs in `maxTestDeviceIds: List<String>`. UMP hashed IDs only affect consent tests. Replace the [initialization call](./initialization.md) with this one, reusing `consent` above.

```kotlin
val result = MaxAds.initialize(
    MaxConfiguration(
        sdkKey = sdkKey,
        consent = consent,
        testDeviceAdvertisingIds = if (isDebug) maxTestDeviceIds else emptyList(),
    ),
    MaxStartupOptions(requireTestMode = isDebug),
)
```

`requireTestMode = true` checks test mode without enabling it. If `Ready.testModeEnabled` is false, requests stay blocked. Check device and MAX settings, then restart. In production, clear both device lists, use `Default` geography and set `requireTestMode = false`.

## Let MAX manage consent

Use `AppManaged` with an HTTPS privacy policy URL. Leave `startFromStoredConsent` off and skip direct UMP refresh and reset calls.

```kotlin
MaxAds.initialize(
    MaxConfiguration(
        sdkKey = sdkKey,
        consent = MaxConsentConfiguration(mode = MaxConsentMode.AppManaged),
    ),
    MaxStartupOptions(
        managedConsent = MaxManagedConsent(privacyPolicyUrl = privacyPolicyUrl),
    ),
)
```

Set `forceGdprForTesting` only in test builds. Reinstall the test app to reset MAX-managed consent.

## iOS tracking authorization

[Configure the usage description](./ios.md) and check `MaxAds.trackingAuthorization()`. To request ATT, call `MaxAds.requestTrackingAuthorization()` from the foreground. The direct UMP flow does not automatically request ATT.

Show only one full-screen ad, privacy form or ATT prompt at a time. During another presentation, a form or ad can return `Busy` and ATT can return its current status. Retry after dismissal.
