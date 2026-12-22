# Consent and UMP testing

For Google UMP, configure a privacy message for the Google application ID declared in the [Android manifest](./android.md) or [iOS Info.plist](./ios.md). Choose one flow with `MaxConsentConfiguration.mode` at [initialization](./initialization.md).

| Mode | Behavior |
| --- | --- |
| `GatherBeforeInitialize` (default) | Update UMP, show a form if required and start MAX when UMP allows ad requests. |
| `InitializeIfAlreadyAllowed` | Update UMP without showing a form. Start MAX only if requests are already allowed. |
| `AppManaged` | The host handles consent before initialization or uses the [MAX-managed flow](#let-max-manage-consent). The SDK skips its direct UMP check. |

Leave `MaxStartupOptions.startFromStoredConsent` at its default `false` to wait for the current update. Enabling it allows startup with valid stored permission once the UMP update begins. Skip MAX initialization and ad requests for children.

Observe `MaxAds.consent` for UMP status. When `MaxAds.privacyOptionsAvailable.value` is true, offer a privacy settings action that calls `MaxAds.showPrivacyOptions()` from a foreground coroutine. Keep the presenter alive until the form closes. Opening a privacy form pauses requests and clears cached ads. Wait for `MaxAds.canRequestAds.value` before reloading.

## Test the UMP form

1. On a physical device, call `MaxAds.refreshConsent(present = false)` from a foreground coroutine. Copy the hashed ID from the UMP log in [Android Logcat](https://developers.google.com/admob/android/privacy#testing) (`addTestDeviceHashedId`) or the [Xcode console](https://developers.google.com/admob/ios/privacy#testing) (`UMPDebugSettings.testDeviceIdentifiers`).
2. Pass the IDs as `umpTestDeviceHashedIds: List<String>`. Use an empty list for emulators and simulators. Pass `isDebug` from the host using Android `BuildConfig.DEBUG` or Swift `#if DEBUG`.
3. Pass the following `consent` to `MaxConfiguration`. Choose `Eea`, `NotEea` or `RegulatedUsState` to simulate a region on test devices. The configured message determines when a form appears.

```kotlin
val consent = MaxConsentConfiguration(
    expectedGoogleAppId = googleAppId,
    testDeviceHashedIds = if (isDebug) umpTestDeviceHashedIds else emptyList(),
    debugGeography = if (isDebug) MaxConsentDebugGeography.Eea
                     else MaxConsentDebugGeography.Default,
)
```

To repeat the form on a test device, wait for any open form to close, then run this in a foreground coroutine. Check `state.error` and `state.canRequestAds`. Restart the app process to repeat MAX startup.

```kotlin
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val state = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

## Test MAX ad delivery

Use your MAX SDK key and MAX ad unit IDs. For `maxTestDeviceIds: List<String>`, supply Android GAIDs or iOS IDFAs. UMP hashed IDs only control UMP tests. Use this call in place of the [standard initialization](./initialization.md) and reuse the `consent` above.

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

`requireTestMode = true` blocks requests unless MAX confirms test mode. It cannot enable test mode on its own. If initialization returns `Ready` but `testModeEnabled` is false, check the device ID and MAX test settings before restarting. For production, use empty device lists, `Default` geography and `requireTestMode = false`.

## Let MAX manage consent

Use `AppManaged` with an HTTPS privacy policy URL. This replaces the direct UMP flow, including its refresh and reset calls.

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

Present one full-screen ad, privacy form or ATT prompt at a time. If another is active, a form or ad can return `Busy` and an ATT request can return the current status. Wait for the active UI to close before trying again.
