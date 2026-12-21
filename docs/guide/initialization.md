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

- For manual loads, observe `MaxAds.state` and `MaxAds.canRequestAds`. Wait for `MaxAds.state.value is MaxInitializationState.Ready` and `MaxAds.canRequestAds.value`.
- [Banner](./banner.md) and [Native](./native-layouts.md) composables observe request permission. Start [full-screen preloading](./full-screen.md) explicitly for the placements you need.
- `MaxStartupOptions.startFromStoredConsent` defaults to `false`. When enabled, a valid stored permission can allow startup after the current UMP update begins. If permission is withdrawn, the SDK blocks loads and clears cached ads.

## Handling timeouts

Noninteractive MAX initialization waits up to 40 seconds for the native callback. Retry with the same configuration and startup options to await the original initialization. Interactive forms have no such deadline. Keep a foreground Activity or scene available.

To supply a custom manager to Compose, see [dependency injection](./diagnostics.md).
