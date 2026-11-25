# Consent and UMP testing {#consent-and-ump-testing}

| Mode | Behavior |
| --- | --- |
| `GatherBeforeInitialize` | Updates UMP, presents a form if required, then checks request permission before MAX startup. |
| `InitializeIfAlreadyAllowed` | Updates UMP without a form; initializes only if UMP permits requests. |
| `AppManaged` | Host or configured MAX flow owns consent; direct UMP startup gating is skipped. |

For direct UMP, configure privacy messages against the correct Google application ID. Observe `MaxAds.consent` and `MaxAds.canRequestAds`, and offer `showPrivacyOptions()` when `MaxAds.privacyOptionsAvailable` is true. `canRequestAds` is the admission decision, not a check for an “accept all” button. `MaxPrivacy` should contain only choices the host has actually collected.

**UMP test setup:** from a foreground coroutine, first call `MaxAds.refreshConsent(configuration = MaxConsentConfiguration(), present = false)`. Find UMP's `addTestDeviceHashedId` message in Android Logcat or `UMPDebugSettings.testDeviceIdentifiers` in the Xcode console. Copy its identifier into local configuration; do not hash GAID/IDFA yourself. Emulators/simulators are already UMP test devices. [Google Android testing](https://developers.google.com/admob/android/privacy#testing) · [Google iOS testing](https://developers.google.com/admob/ios/privacy#testing)

Pass the platform-specific hashed ID and host build flag into shared code. Android can supply `BuildConfig.DEBUG`; iOS can choose a Boolean with Swift `#if DEBUG`. The SDK does not supply the example's `isDebug`, identifiers or SDK key:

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

For simulators, replace the device list with `emptyList()`; for several physical devices, list each UMP identifier. `Eea`, `NotEea` and `RegulatedUsState` simulate supported test regions; `Default` disables the override. Overrides work on test devices and do not replace dashboard messages. Release should use an empty test-device list and `Default`; the SDK does not strip explicit settings automatically.

```kotlin
// Debug-only action, after any active consent form has closed:
if (isDebug) {
    MaxAds.resetConsentForTesting()
    val consentState = MaxAds.refreshConsent(configuration = consent, present = true)
}
```

Run reset/refresh from a foreground coroutine. Reset is development-only, rejects during active forms and does not undo MAX initialization; restart the app process to retest SDK startup. `present = true` shows a form only if required. Check returned errors. Information updates have a 20-second callback bound after the native request starts; active user forms have no deadline. Duplicate form actions return Busy.

**MAX test mode is separate.** `MaxConfiguration.testDeviceAdvertisingIds` takes Android GAID/iOS IDFA before the first MAX initialization. `MaxStartupOptions.requireTestMode = true` gates ads on MAX reporting test mode; it does not turn test mode on or configure UMP. UMP hashed IDs and MAX advertising IDs are different identifiers.

**MAX-managed consent:** choose one form owner. To let MAX handle its startup privacy flow, use an HTTPS policy URL:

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

Do not combine that flow with direct UMP refresh/reset actions. Reset MAX-managed consent by reinstalling the test app. ATT remains an explicit host action through `trackingAuthorization()` / `requestTrackingAuthorization()`; it is not automatically added to direct UMP initialization. For users who qualify as children, skip MAX initialization and use; MAX exposes no child-directed SDK mode.
