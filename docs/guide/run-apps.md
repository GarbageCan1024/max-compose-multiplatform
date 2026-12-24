# Run the included apps

For your own KMP project, see [installation](./installation.md). The settings below apply only to the apps in this repository. Run Gradle with JDK 21 on both platforms.

To try **Native layout preview**, run either app without credentials. To load test ads, provide your MAX SDK key, a MAX test device ID and an ad unit ID for the format you want to try.

## Android

Keep `sdk.dir` in the root `local.properties` and add the test settings without quotes. Sync Gradle and run `androidApp` in Android Studio.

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

Use the current platform’s MAX ad unit IDs. Leave unused formats empty. Separate multiple device IDs with commas. UMP uses its own hashed device IDs.

| Optional setting | Value |
| --- | --- |
| `MAX_APP_INTERSTITIAL`, `MAX_APP_REWARDED`, `MAX_APP_APP_OPEN` | Interstitial, Rewarded or App Open unit ID |
| `MAX_APP_NATIVE` | Native unit ID configured for manual binding |
| `MAX_APP_UMP_APP_ID` | Google application ID (`ca-app-pub-…~…`). Leaving it empty selects `AppManaged` in these apps. |
| `MAX_APP_UMP_TEST_DEVICE_IDS` | Hashed IDs from [UMP](./consent.md) |

Rebuild and select **Initialize MAX**. If the button is missing, check `MAX_APP_SDK_KEY` and `MAX_APP_TEST_DEVICE_IDS`. The apps only request ads when MAX confirms test mode. Use **Load diagnostics** to check configuration and requests.
