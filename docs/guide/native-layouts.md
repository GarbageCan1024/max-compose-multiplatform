# Native layouts

Set the MAX Native unit to manual binding and create a [placement](./placements.md). If the iOS unit can serve Google ads, [configure its Native container](./ios.md#google-mediated-native-ads) before preloading.

After [initialization](./initialization.md), call `MaxNativeAd(placement)` for the default card. To customize a template, pass `MaxNativeTemplates.compact()`, `medium()` or `feedCard()` as the layout. Each accepts a `MaxNativePalette` and a localized `adLabel`.

## Custom card in commonMain

Each `asset(...)` reserves a slot. MAX native views supply the content and handle clicks and impressions. Pass a localized label such as “Ad” to `ArticleAd`.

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

Reuse `articleAdLayout` in a [feed or pool](./native-feeds.md). To use a Compose font, create `MaxNativeSlotStyle(family = rememberMaxNativeFontFamily(fontFamily))` in a composable and pass it to `asset`.

## Offline preview

`MaxNativeLayoutPreview` uses mock assets without initializing MAX or requesting ads.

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
- Clipping the title, attribution, privacy control or action button can prevent display. Place host controls such as a close button outside the ad view.
