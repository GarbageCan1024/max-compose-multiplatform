# Run the included apps

These settings apply only to the apps in this repository. To use the SDK in your own KMP app, start with [installation](./installation.md).

Run either host and choose **Native layout preview** to view layouts without an SDK key. To load ads, fill in the settings for that host and rebuild.

## Android

Use JDK 17 and the Android SDK specified in the version catalog. Add the following unquoted values to the root `local.properties`, preserving `sdk.dir`. Sync Gradle in Android Studio and run `androidApp`.

```properties
MAX_APP_SDK_KEY=YOUR_MAX_SDK_KEY
MAX_APP_BANNER=YOUR_ANDROID_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL=
MAX_APP_REWARDED=
MAX_APP_NATIVE=
MAX_APP_APP_OPEN=
MAX_APP_TEST_DEVICE_IDS=YOUR_ANDROID_GAID
MAX_APP_UMP_APP_ID=
MAX_APP_UMP_TEST_DEVICE_IDS=
```

## iOS

The repository app targets **iOS 27.3**. Use Xcode with the matching iOS platform components and a compatible simulator or signed device. Add the following settings to `iosApp/Local.xcconfig`. Open `iosApp/MaxCmpApp.xcodeproj` and run the `MaxCmp` scheme. For a device, set your signing team and bundle identifier.

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL =
MAX_APP_REWARDED =
MAX_APP_NATIVE =
MAX_APP_APP_OPEN =
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_UMP_APP_ID =
MAX_APP_UMP_TEST_DEVICE_IDS =
```

## Load test ads

1. Set `MAX_APP_SDK_KEY` and `MAX_APP_TEST_DEVICE_IDS`. Use Android GAIDs or iOS IDFAs separated by commas.
2. Enter your platform-specific MAX ad unit IDs for the formats you want to try. Leave unused formats empty.
3. To use UMP, set `MAX_APP_UMP_APP_ID` to the platform’s Google application ID (`ca-app-pub-…~…`). For [UMP testing](./consent.md), supply the comma-separated hashed identifiers from UMP in `MAX_APP_UMP_TEST_DEVICE_IDS`. Leaving the application ID empty selects `AppManaged` in these hosts.
4. Rebuild, select **Initialize MAX** and check that MAX reports test mode. These apps require test mode for ad requests. Inspect **Networks** and **Load diagnostics** if a placement fails to load.
