# Run the included apps {#run-the-apps}

`shared` contains the Compose app; `androidApp` and `iosApp` are its platform hosts. The Native layout preview works without ad credentials.

For Android, append the following settings to the project's root `local.properties`, keeping its existing `sdk.dir` entry. Replace the placeholders with your own values and leave unused formats empty:

```properties
# local.properties: append below the existing sdk.dir entry.
# Values are unquoted. Leave unused settings empty.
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

`MAX_APP_TEST_DEVICE_IDS` accepts comma-separated Android GAIDs. To exercise direct UMP, set `MAX_APP_UMP_APP_ID` to the Google Android application ID (`ca-app-pub-…~…`) and `MAX_APP_UMP_TEST_DEVICE_IDS` to comma-separated UMP hashed test-device IDs. These are different from MAX advertising IDs.

Open Android Studio normally, sync the project and run `androidApp`. The host reads these settings from `local.properties` at build time and generates `BuildConfig` automatically; the UMP Manifest entry uses the same configured application ID. After editing the file, sync and rebuild. `MAX_APP_*` environment variables and `.env` files are not read. Missing settings default to empty strings; an omitted/blank UMP ID leaves direct UMP inactive and uses Google's sample app ID in the Manifest so the host still builds.

For iOS, put the following settings in `iosApp/Local.xcconfig`, which is included by [AdConfiguration.xcconfig](https://github.com/GarbageCan1024/max-compose-multiplatform/blob/master/iosApp/AdConfiguration.xcconfig). Replace the placeholders with iOS-specific values and leave unused formats empty:

```xcconfig
MAX_APP_SDK_KEY = YOUR_MAX_SDK_KEY
MAX_APP_BANNER = YOUR_IOS_BANNER_AD_UNIT_ID
MAX_APP_INTERSTITIAL =
MAX_APP_REWARDED =
MAX_APP_NATIVE =
MAX_APP_APP_OPEN =
MAX_APP_TEST_DEVICE_IDS = YOUR_IOS_IDFA
MAX_APP_UMP_APP_ID = ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy
MAX_APP_UMP_TEST_DEVICE_IDS = YOUR_UMP_HASHED_TEST_DEVICE_ID
```

MAX test-device IDs use comma-separated iOS IDFAs; UMP uses its own comma-separated hashed identifiers. Set `MAX_APP_UMP_APP_ID` to your real iOS Google application ID for direct UMP or the Google ad network; the host writes it into `GADApplicationIdentifier`. An empty value selects app-managed consent in the included host. Rebuild the app after changing these settings.

Run `androidApp` from Android Studio, or open [MaxCmpApp.xcodeproj](https://github.com/GarbageCan1024/max-compose-multiplatform/tree/master/iosApp/MaxCmpApp.xcodeproj) and run scheme `MaxCmp` from Xcode with your signing settings. The hosts require a MAX key and test-device IDs to enable initialization, and require MAX test mode for ad admission. Use your own MAX units; there are no universal MAX test unit IDs. UMP region simulation can be configured in `shared` using the [UMP testing example](./consent).
