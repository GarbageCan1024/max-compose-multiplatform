# Native layouts {#native-layouts}

Use `MaxNativeAd(placement)` for a built-in card, or declare a layout in `commonMain`:

```kotlin
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import dev.garbage.max.cmp.nativead.*

val nativeLayout = maxNativeAdLayout(gapDp = 8) {
    row(gapDp = 8) {
        asset(MaxNativeAsset.Icon)
        column(gapDp = 2) {
            attribution("Sponsored")
            asset(MaxNativeAsset.Title,
                textStyle = MaxNativeTextStyle(sizeSp = 17, bold = true, maxLines = 2))
            asset(MaxNativeAsset.Advertiser)
        }
        asset(MaxNativeAsset.PrivacyOptions)
    }
    asset(MaxNativeAsset.Media)
    asset(MaxNativeAsset.Body)
    asset(MaxNativeAsset.CallToAction)
}

// In composition, after configuring the placement:
MaxNativeAd(articleNative, nativeLayout, Modifier.fillMaxWidth())
```

Remember the layout instance when retaining mounted views. Include a title, localized ad attribution and privacy-options slot; each asset may occur only once. The privacy target reserves at least 32 logical units. Give the composable bounded width and enough height; optional missing assets are omitted and a layout that cannot fit stays unmounted. Do not intercept native ad taps with Compose click handlers or overlays. Configure the MAX Native unit for manual binding.

| Layout need | API |
| --- | --- |
| Containers and spacing | `row`, `column`, `box`, `spacer`, per-side `MaxNativeInsets` |
| Size and placement | `MaxNativeBox`, `MaxNativeSize`, weights, min/max dimensions, fractions, aspect ratios, offsets, main/cross-axis alignment |
| Appearance | Background, border, opacity, corner radius, clipping, stacking and shadow |
| Text and CTA | `MaxNativeTextStyle`, `MaxNativeSlotStyle`, `MaxNativeButtonStyle`, `callToAction` |
| Fonts | `rememberMaxNativeFontFamily` for Compose/resource fonts; native font names, system families or bundled bytes |
| Templates | `MaxNativeTemplates.compact`, `medium`, `feedCard`, with `MaxNativePalette` |
| Offline preview | `MaxNativeLayoutPreview(layout)`, `layout.preview`, `validateMaxNativeAdLayout` |

Use content-sized text (`MaxNativeBox().wrapContentHeight()`) to accommodate accessibility font sizes. iOS Dynamic Type remeasures the bound view. Keep title, CTA, attribution and privacy controls visible; layouts that obscure required targets are rejected. Preview does not request an ad.

The same layout works with a placement, `MaxNativePool` or `MaxNativeLease`. Composition owns leases it acquires; manually acquired leases/pools must be closed by their owner, including a lease that never attaches.
