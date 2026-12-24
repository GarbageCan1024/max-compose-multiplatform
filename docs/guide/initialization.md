# Initialization

After [Android](./android.md) or [iOS](./ios.md) setup, initialize MAX once per process while the app is in the foreground. If you fetch the SDK key remotely, wait for a nonblank value. Put `AdsRoot` above navigation in `commonMain`. The optional `expectedGoogleAppId` checks the Google app ID in the manifest or `Info.plist`.

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.garbage.max.cmp.*

@Composable
fun AdsRoot(
    sdkKey: String,
    googleAppId: String,
    onFailure: (MaxAdError) -> Unit,
    retryKey: Int = 0,
    content: @Composable () -> Unit,
) {
    LaunchedEffect(sdkKey, googleAppId, retryKey) {
        val result = MaxAds.initialize(
            MaxConfiguration(
                sdkKey = sdkKey,
                consent = MaxConsentConfiguration(expectedGoogleAppId = googleAppId),
            ),
        )
        if (result is MaxInitializationState.Failed) onFailure(result.error)
    }
    content()
}
```

The app can render while [UMP](./consent.md) updates consent and displays any required form. By default, MAX starts only when UMP allows ad requests.

## When to request ads

[Banner](./banner.md) and [Native](./native-layouts.md) observe permission automatically. For manual loads and [preloading](./full-screen.md), wait for `MaxAds.canRequestAds.value` to be true. It includes the `Ready` check and can change when privacy settings open.

## Initialization failures and retries

Inspect `error.kind` and `error.message` in `onFailure`. Once resolved, increment `retryKey` or, outside Compose, call `MaxAds.initialize` again from a foreground coroutine.

| Error | What to do |
| --- | --- |
| `NoHost` | The SDK waited up to 2 seconds for a presenter. Retry with a resumed Activity or a single active iOS window. |
| `Busy` | Wait for the current ad or privacy prompt to close. |
| `Consent` | Check `MaxAds.consent.value`. Wait for permission before retrying. |
| `Timeout` | Check connectivity if the UMP update times out (20 seconds). For noninteractive MAX startup (40 seconds per call), retry with the same configuration and options to keep waiting for the original callback. |
| `Configuration` | Check the SDK key, platform IDs and [publisher settings](./mediation.md). Once MAX accepts startup, keep the configuration and options unchanged for the process. |

Interactive forms have no timeout. Keep the presenter available until the form closes.
