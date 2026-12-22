# Consent and UMP testing

| Mode | Behavior |
| --- | --- |
| `GatherBeforeInitialize` (default) | Updates UMP, presents a form if required, then checks request permission before MAX startup. |
| `InitializeIfAlreadyAllowed` | Updates UMP without a form; initializes only if UMP permits requests. |
| `AppManaged` | Host or configured MAX flow owns consent; direct UMP startup gating is skipped. |

For direct UMP, associate a privacy message with the Google application ID in your [Android manifest](./android.md) or [iOS Info.plist](./ios.md). Observe `MaxAds.consent` and `MaxAds.canRequestAds`. Permission to request ads can depend on the region and the choices made in the form. Only pass choices the host has collected to `MaxPrivacy`.

When `MaxAds.privacyOptionsAvailable.value` is true, offer a privacy settings action that calls `MaxAds.showPrivacyOptions()` from a foreground coroutine.

Full-screen ads (including automatic App Open), UMP forms, MAX-managed privacy UI and ATT prompts requested through the SDK are mutually exclusive. A conflicting form or full-screen request returns `Busy`. An ATT request returns the current authorization status. Retry after the active UI closes. Handing off a privacy form pauses ad requests and clears inventory. Reload after permission is restored.

Once a native form is on screen, cancelling the calling coroutine cannot dismiss it. The SDK waits for the native completion callback even if the app stays in the background. If the callback never arrives, ad requests and further presentations remain blocked for that session. Keep the presenter alive and observe `MaxAds.canRequestAds` before resuming ads.

Use the [initialization retry guide](./initialization.md) for UMP timeouts and missing presenters. Leave `startFromStoredConsent` off to wait for the current update. Opt in only if the app intends to allow early initialization with valid stored permission.

For users who qualify as children, skip MAX initialization and ad requests. MAX has no child-directed SDK mode.

## Test the UMP form

To find a physical device’s test ID, call `MaxAds.refreshConsent(configuration = MaxConsentConfiguration(), present = false)` from a foreground coroutine. Find UMP's `addTestDeviceHashedId` message in Android Logcat or `UMPDebugSettings.testDeviceIdentifiers` in the Xcode console. Copy its identifier into local configuration; do not hash GAID/IDFA yourself. Emulators/simulators are already UMP test devices. [Google Android testing](https://developers.google.com/admob/android/privacy#testing) · [Google iOS testing](https://developers.google.com/admob/ios/privacy#testing)

Pass `isDebug`, the UMP device ID and the MAX SDK key from the host. Android can supply `BuildConfig.DEBUG`. On iOS, use Swift `#if DEBUG` to choose the flag.

```kotlin
val consent = MaxConsentConfiguration(
    mode = MaxConsentMode.GatherBeforeInitialize,
    testDeviceHashedIds =
        if (isDebug) listOf(umpTestDeviceHashedId) else emptyList(),
    debugGeography =
        if (isDebug) MaxConsentDebugGeography.Eea
        else MaxConsentDebugGeography.Default,
)
val result = MaxAds.initialize(
    MaxConfiguration(sdkKey = hostSdkKey, consent = consent),
)
```

Use `emptyList()` for simulators or list the UMP identifiers of your physical devices. On test devices, choose `Eea`, `NotEea` or `RegulatedUsState` to test a configured message. For Release builds, pass an empty list and `Default` to disable overrides.

```kotlin
// Debug only, after the current form closes
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val consentState = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

Reset from a foreground coroutine after any active form closes. Restart the process to test MAX startup again. `present = true` shows a form only when required. Check the returned state for errors. Information updates time out after 20 seconds. Active forms have no deadline, and duplicate requests return `Busy`.

## Test MAX ad delivery

Pass Android GAIDs or iOS IDFAs in `MaxConfiguration.testDeviceAdvertisingIds` before the first initialization. UMP uses its own hashed identifiers. To block requests until MAX reports test mode, pass `MaxStartupOptions(requireTestMode = true)`. This option alone cannot enable test mode.

## Let MAX manage consent

For a single MAX-managed form flow, choose `AppManaged` and supply an HTTPS privacy policy URL. Keep direct UMP refresh and reset actions disabled.

```kotlin
MaxAds.initialize(
    MaxConfiguration(
        sdkKey = hostSdkKey,
        consent = MaxConsentConfiguration(mode = MaxConsentMode.AppManaged),
    ),
    MaxStartupOptions(
        managedConsent = MaxManagedConsent(privacyPolicyUrl = privacyPolicyUrl),
    ),
)
```

Set `forceGdprForTesting` only in a test build. A managed start with this option off uses the default geography. If native settings or startup are rejected synchronously, the SDK restores the previous consent flow settings before you retry. To reset the MAX-managed consent flow, reinstall the test app.

## iOS tracking authorization

The host can check `MaxAds.trackingAuthorization()` and explicitly call `MaxAds.requestTrackingAuthorization()` after [configuring the usage description](./ios.md). The direct UMP flow does not request ATT automatically.

Concurrent callers share one ATT request. While waiting for the app to return to the foreground, the SDK cancels the pending prompt if all callers leave.

After presenting ATT, the caller waits up to 60 seconds. If the result is still `NotDetermined`, the SDK keeps the presentation slot until iOS calls back or reports a definitive status. Repeated calls during this interval do not launch another prompt. Defer full-screen ads and privacy forms until the slot is free.
