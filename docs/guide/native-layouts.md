# Native layouts

Use `MaxNativeAd(placement)` for a built-in card. For a custom layout, define the assets in `commonMain` and pass the layout to `MaxNativeAd`.

```kotlin
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxNativeAd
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

@Composable
fun ArticleAd(articleNative: MaxPlacement) {
    MaxNativeAd(articleNative, nativeLayout, Modifier.fillMaxWidth())
}
```

Keep a stable layout instance using a top-level value or `remember`. Include a title, localized ad attribution and privacy-options slot. Each asset may occur only once. The privacy target reserves at least 32 logical units. Give the composable bounded width and enough height. Optional missing assets are omitted and a layout that cannot fit stays unmounted. Do not intercept native ad taps with Compose click handlers or overlays. Configure the MAX Native unit for manual binding.

| Layout need | API |
| --- | --- |
| Containers and spacing | `row`, `column`, `box`, `spacer`, per-side `MaxNativeInsets` |
| Size and placement | `MaxNativeBox`, `MaxNativeSize`, weights, min/max dimensions, fractions, aspect ratios, offsets, main/cross-axis alignment |
| Appearance | Background, border, opacity, corner radius, clipping, stacking and shadow |
| Text and CTA | `MaxNativeTextStyle`, `MaxNativeSlotStyle`, `MaxNativeButtonStyle`, `callToAction` |
| Fonts | `rememberMaxNativeFontFamily` for Compose/resource fonts; native font names, system families or bundled bytes |
| Templates | `MaxNativeTemplates.compact`, `medium`, `feedCard`, with `MaxNativePalette` |
| Offline preview | `MaxNativeLayoutPreview(layout)`, `layout.preview`, `validateMaxNativeAdLayout` |

Use content-sized text (`MaxNativeBox().wrapContentHeight()`) to accommodate accessibility font sizes. iOS Dynamic Type remeasures the bound view. Keep title, CTA, attribution and privacy controls visible. Check the final bounds after offsets and parent modifiers. The layout is rejected if a protected target is outside the ad, clipped, covered, or has an effective opacity of 0.01 or less. Keep the privacy control clearly visible. Choose visible text colors for attribution, title and CTA. Leave space for the CTA label after padding. A button whose padding consumes its entire content area cannot be mounted. Preview does not request an ad.

The same layout works with a placement, [Native feed](./native-feeds.md), `MaxNativePool` or `MaxNativeLease`. Composition owns leases it acquires. Close any pool and lease you acquire manually, even when its view never attaches.
