# Run the included apps

These settings apply only to the repository apps. For your own KMP project, see [installation](./installation.md). Select **Native layout preview** in either app to try a layout without credentials.

## Android

Run Gradle with JDK 21. Keep `sdk.dir` in the root `local.properties` and add unquoted values for the ads you want to load. Sync Gradle and run `androidApp` in Android Studio.

```properties
MAX_APP_SDK_KEY=YOUR_MAX_SDK_KEY
MAX_APP_TEST_DEVICE_IDS=YOUR_ANDROID_GAID
MAX_APP_BANNER=YOUR_ANDROID_BANNER_AD_UNIT_ID
```

## iOS

Add the settings to `iosApp/Local.xcconfig`. Open `iosApp/MaxCmpApp.xcodeproj` in Xcode and run the `MaxCmp` scheme on iOS 27.3 or later. For a device, set your signing team and bundle identifier.

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
```

## Load test ads

Use the current platform’s MAX ad unit IDs. Leave unused formats empty. Separate multiple device IDs with commas.

| Optional setting | Value |
| --- | --- |
| `MAX_APP_INTERSTITIAL`, `MAX_APP_REWARDED`, `MAX_APP_APP_OPEN` | Interstitial, Rewarded or App Open unit ID |
| `MAX_APP_NATIVE` | Native unit ID configured for manual binding |
| `MAX_APP_UMP_APP_ID` | Google application ID (`ca-app-pub-…~…`). Leaving it empty selects `AppManaged` in these apps. |
| `MAX_APP_UMP_TEST_DEVICE_IDS` | Hashed IDs from [UMP](./consent.md) |

Rebuild and select **Initialize MAX**. The apps request ads only when MAX reports test mode. Use **Load diagnostics** to check configuration and requests.
