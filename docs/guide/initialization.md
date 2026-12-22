# Initialization

Complete the [Android](./android.md) or [iOS](./ios.md) host setup first. Initialize once per process from a foreground coroutine. In Compose, place `AdsRoot` above your navigation host. All screens use the same `MaxAds` session.

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.garbage.max.cmp.*

@Composable
fun AdsRoot(sdkKey: String, googleAppId: String, content: @Composable () -> Unit) {
    LaunchedEffect(sdkKey, googleAppId) {
        MaxAds.initialize(
            MaxConfiguration(
                sdkKey = sdkKey,
                consent = MaxConsentConfiguration(
                    mode = MaxConsentMode.GatherBeforeInitialize,
                    expectedGoogleAppId = googleAppId,
                ),
            ),
        )
    }
    content()
}
```

Pass the MAX SDK key and the current platform’s Google application ID. `expectedGoogleAppId` checks the ID declared in the Android manifest or iOS `Info.plist`. Keep these values stable throughout the session.

## When to request ads

The default [UMP flow](./consent.md) updates consent information, shows a form when required and checks permission to request ads before starting MAX. The rest of the app can render while this runs.

Concurrent callers with the same configuration share one initialization. If all callers cancel before UMP presents its form, a late information update cannot open the form or start MAX on their behalf. Once a form is on screen, keep its presenter alive. Once MAX accepts the request, cancelling a caller cannot cancel native startup.

If the user opens privacy options after an earlier successful refresh, default initialization waits for the current choice. The SDK checks permission again after startup hooks finish. When permission is withdrawn, wait for a new valid choice before retrying initialization.

- For manual loads, observe `MaxAds.state` and `MaxAds.canRequestAds`. Wait for `MaxAds.state.value is MaxInitializationState.Ready` and `MaxAds.canRequestAds.value`.
- [Banner](./banner.md) and [Native](./native-layouts.md) composables observe request permission. Start [full-screen preloading](./full-screen.md) explicitly for the placements you need.
- `MaxStartupOptions.startFromStoredConsent` defaults to `false`. When enabled, a valid stored permission can allow startup after the current UMP update begins. If permission is withdrawn, the SDK blocks loads and clears cached ads.

## Initialization failures and retries

With default UMP startup, a 20-second consent information timeout returns `Failed(Timeout)`. If the foreground presenter is unavailable for two seconds, the operation returns `Failed(NoHost)`. Neither case starts MAX using cached permission. Restore the network or presenter and retry. A timeout **after** MAX accepts startup has a different recovery path described below.

With MAX-managed consent, the SDK checks for a foreground presenter both before startup hooks and again after `BeforeSdk`. If the app leaves the foreground during a hook and the presenter is unavailable for two seconds, initialization returns `Failed(NoHost)`. Retry when an Activity or scene is active again.

If the native startup call fails synchronously with `Configuration`, correct the configuration and call `MaxAds.initialize` again. Keep the configuration fixed once the native SDK accepts startup.

When setting privacy flags explicitly, follow the [privacy recovery instructions](./mediation.md) if a failure names `hasUserConsent` or `doNotSell`. Never guess a value to resume loading.

Noninteractive MAX initialization waits up to 40 seconds for the native callback. Retry with the same configuration and startup options to await the original initialization. Interactive forms have no such deadline. Keep a foreground Activity or scene available.

To supply a custom manager to Compose, see [dependency injection](./diagnostics.md).
