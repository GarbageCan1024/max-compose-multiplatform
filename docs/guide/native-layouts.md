# Native layouts

Configure the MAX Native ad unit for manual binding and create a [placement](./placements.md). After [initialization](./initialization.md), call `MaxNativeAd(placement)` for the built-in card. If the iOS placement can serve Google ads, [configure the Google Native container](./ios.md#google-mediated-native-ads) before the first preload.

## Custom card in commonMain

Each `asset(...)` reserves space for content supplied by MAX. Pass a localized label such as “Ad” to `ArticleAd`. This layout uses a 48 dp circular icon, a two-line title and a rounded action button. MAX binds the assets and handles taps and impressions on Android and iOS.

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.*
import dev.garbage.max.cmp.nativead.*

fun articleAdLayout(adLabel: String) = maxNativeAdLayout(gapDp = 8) {
    row(gapDp = 8, verticalAlignment = MaxNativeAlignment.Center) {
        attribution(adLabel, box = MaxNativeBox().wrapContentHeight())
        asset(MaxNativeAsset.PrivacyOptions)
    }
    asset(MaxNativeAsset.Media)
    row(gapDp = 8, verticalAlignment = MaxNativeAlignment.Center) {
        asset(
            MaxNativeAsset.Icon,
            heightDp = 48,
            box = MaxNativeBox(widthDp = 48, clip = MaxNativeClip.Circle),
        )
        asset(
            MaxNativeAsset.Title,
            box = MaxNativeBox().wrapContentHeight(),
            textStyle = MaxNativeTextStyle(
                sizeSp = 17, color = 0xff172554.toInt(), bold = true, maxLines = 2,
            ),
        )
    }
    callToAction(MaxNativeButtonStyle(cornerRadiusDp = 12))
}

@Composable
fun ArticleAd(placement: MaxPlacement, adLabel: String) {
    val layout = remember(adLabel) { articleAdLayout(adLabel) }
    MaxNativeAd(placement, layout)
}
```

Use the same layout in a [feed or pool](./native-feeds.md). For a ready-made alternative, choose `MaxNativeTemplates.compact()`, `medium()` or `feedCard()` and pass `adLabel` and a `MaxNativePalette`. Use `MaxNativeSlotStyle(family = rememberMaxNativeFontFamily(fontFamily))` in a composable to reuse a Compose font.

## Offline preview

Use the layout and imports above. `MaxNativeLayoutPreview` uses mock assets and works without MAX initialization or an ad request.

```kotlin
@Composable
fun ArticleAdPreview() {
    val layout = remember { articleAdLayout("Ad") }
    MaxNativeLayoutPreview(layout, mediaAspectRatio = 16.0 / 9.0)
}
```

Pass an `assets` map to try long titles or omit the icon. Use `layout.preview(widthDp = 320.0)` to inspect the measured bounds and `validateMaxNativeAdLayout { … }` to check asset declarations.

## Layout requirements

- Include one title, one attribution and one privacy slot. Declare each asset at most once. Reserve at least 32 × 32 dp of clear space for `PrivacyOptions`.
- Provide a bounded width and enough height. Missing optional assets collapse by default. Use `wrapContentHeight()` for scalable text and leave room for the button label after padding.
- Keep the title, attribution, privacy control and action button legible and unobstructed. A layout that clips or covers these elements may fail to mount. Place host controls such as a close button outside the ad view to keep native taps intact.
