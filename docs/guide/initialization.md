# Initialization {#initialization}

Create a stable configuration from host settings and initialize once from a foreground coroutine. All screens share the same process-wide MAX session:

```kotlin
import androidx.compose.runtime.*
import dev.garbage.max.cmp.*
import dev.garbage.max.cmp.compose.*

@Composable
fun AdsRoot(configuration: MaxConfiguration, content: @Composable () -> Unit) {
    val manager: MaxAdManager = MaxAds
    LaunchedEffect(manager, configuration) {
        manager.initialize(configuration)
    }
    CompositionLocalProvider(LocalMaxAdSource provides manager) {
        content()
    }
}

val configuration = MaxConfiguration(
    sdkKey = hostSdkKey,
    consent = MaxConsentConfiguration(
        mode = MaxConsentMode.GatherBeforeInitialize,
        expectedGoogleAppId = hostGoogleAppId,
    ),
)
```

`hostSdkKey` and `hostGoogleAppId` are app-supplied values. `expectedGoogleAppId` validates the native declaration. Ad-dependent actions should wait for `MaxInitializationState.Ready` and `MaxAds.canRequestAds`; Compose ad views already observe request admission.

With the default direct UMP flow, initialization updates consent, shows a form if required, waits for its completion and checks UMP's `canRequestAds` before starting MAX. `startFromStoredConsent` defaults to false; enabling it explicitly allows startup from valid stored permission after the current information request begins. A later withdrawal blocks loads and invalidates cached inventory. Initialization alone does not preload every placement.

Native noninteractive initialization has a 40-second callback bound. Retry a timeout with the same configuration and startup options; the wrapper awaits the original native initialization. MAX-managed interactive consent has no such UI deadline. Keep a foreground Activity/scene available.
