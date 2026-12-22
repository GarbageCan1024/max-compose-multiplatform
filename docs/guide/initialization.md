# Initialization

After [Android](./android.md) or [iOS](./ios.md) setup, initialize MAX once per app process. Call this `commonMain` composable above your navigation host when the app is in the foreground. Pass the MAX SDK key and the current platform’s Google application ID. The optional `expectedGoogleAppId` checks the value in the manifest or `Info.plist`.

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

The rest of your app can render while MAX CMP updates UMP, presents a form if required and checks whether ads are allowed. The default flow starts MAX only when UMP permits requests. See [consent modes and test devices](./consent.md) for alternatives.

## When to request ads

[Banner](./banner.md) and [Native](./native-layouts.md) composables observe request permission. For manual loads and [full-screen preloading](./full-screen.md), wait for both `MaxAds.state.value is MaxInitializationState.Ready` and `MaxAds.canRequestAds.value`. Permission can change after startup, for example when the user opens privacy settings.

## Initialization failures and retries

Use `onFailure` to inspect `error.kind` and `error.message`. After resolving the issue, increment `retryKey` to retry. Outside Compose, call `MaxAds.initialize` again from a foreground coroutine.

| Error | What to do |
| --- | --- |
| `NoHost` | The SDK waited up to 2 seconds for a presenter. Retry with a resumed Activity or a single active iOS window. |
| `Busy` | Wait for the current ad or privacy prompt to close. |
| `Consent` | Check `MaxAds.consent.value`. Wait for permission before retrying. |
| `Timeout` | UMP information updates time out after 20 seconds. Check connectivity. If MAX has already started, retry with the same configuration and options to continue waiting for its callback. Noninteractive MAX startup waits up to 40 seconds per call. |
| `Configuration` | Check the SDK key, platform IDs and [publisher settings](./mediation.md). Once MAX accepts startup, keep the configuration and options unchanged for the process. |

Interactive forms have no timeout. Keep the presenter available until the form closes.
