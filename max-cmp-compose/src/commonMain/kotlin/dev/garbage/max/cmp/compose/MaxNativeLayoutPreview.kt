package dev.garbage.max.cmp.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import dev.garbage.max.cmp.nativead.MaxNativeFontWeight
import dev.garbage.max.cmp.nativead.applyTo
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import dev.garbage.max.cmp.nativead.MaxNativeTextMeasurer
import dev.garbage.max.cmp.nativead.MaxNativeTextSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import dev.garbage.max.cmp.nativead.MaxNativeAlignment
import dev.garbage.max.cmp.nativead.MaxNativeSlotStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import dev.garbage.max.cmp.nativead.MaxNativeAsset
import dev.garbage.max.cmp.nativead.preview

/**
 * Previews [layout] with mock assets without initializing MAX or sending ad requests.
 * Omit optional entries from [assets] to test missing content, and set [mediaAspectRatio]
 * to test media sizing. [fontResolver] maps native slot styles to preview fonts.
 * Use a live test ad to verify native binding and click handling.
 */
@Composable
public fun MaxNativeLayoutPreview(
    layout: MaxNativeAdLayout,
    modifier: Modifier = Modifier,
    assets: Map<MaxNativeAsset, String> = MaxNativeAsset.entries.associateWith { it.name },
    mediaAspectRatio: Double? = null,
    fontResolver: (MaxNativeSlotStyle) -> FontFamily? = { null },
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val nativeTextMeasurer = remember(textMeasurer, density, fontResolver) {
        MaxNativeTextMeasurer { text, style, options, width ->
            val result = textMeasurer.measure(text, TextStyle(
                fontSize = style.resolvedSizeSp.sp,
                fontWeight = when (style.resolvedWeight) {
                    MaxNativeFontWeight.Normal -> FontWeight.Normal
                    MaxNativeFontWeight.Medium -> FontWeight.Medium
                    MaxNativeFontWeight.Bold -> FontWeight.Bold
                },
                fontFamily = fontResolver(options) ?: options.family?.composeFamily() ?: namedFamily(options.fontFamily),
            ), maxLines = style.maxLines, constraints = Constraints(maxWidth = (width * density.density).toInt().coerceAtLeast(1)))
            MaxNativeTextSize(result.size.width / density.density.toDouble(), result.size.height / density.density.toDouble())
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (!constraints.hasBoundedWidth) return@BoxWithConstraints
        val width = maxWidth.value.toDouble()
        val preview = remember(layout, width, assets, mediaAspectRatio, nativeTextMeasurer) {
            layout.preview(width, assets, mediaAspectRatio, nativeTextMeasurer)
        } ?: return@BoxWithConstraints
        Box(Modifier.fillMaxWidth().height(preview.heightDp.dp).clipToBounds()) {
            for (element in preview.elements) {
                var position = Modifier.absoluteOffset(element.xDp.dp, element.yDp.dp)
                    .requiredSize(element.widthDp.dp, element.heightDp.dp)
                if (element.clips.isNotEmpty()) position = position.drawWithContent {
                    val paths = element.clips.map { clip ->
                        val x = (clip.xDp - element.xDp).dp.toPx()
                        val y = (clip.yDp - element.yDp).dp.toPx()
                        Path().apply {
                            addRoundRect(RoundRect(x, y, x + clip.widthDp.dp.toPx(), y + clip.heightDp.dp.toPx(),
                                CornerRadius(clip.radiusDp.dp.toPx())))
                        }
                    }
                    withTransform({ paths.forEach { clipPath(it) } }) { this@drawWithContent.drawContent() }
                }
                if (element.opacity != 1f) position = position.alpha(element.opacity)
                val shape = RoundedCornerShape(element.radiusDp.dp)
                if (element.elevationDp > 0f) position = position.shadow(element.elevationDp.dp, shape, clip = false)
                element.background?.let { position = position.background(Color(it), shape) }
                element.border?.let { position = position.border(it.resolvedWidthDp.dp, Color(it.color), shape) }
                val style = element.textStyle
                val text = element.text
                if (style != null && !text.isNullOrEmpty()) {
                    val button = element.slotStyle?.button
                    if (button != null) position = position.padding(horizontal = button.horizontalPaddingDp.dp)
                    BasicText(button?.textCase?.applyTo(text) ?: text, position, style = TextStyle(
                        color = Color(style.color),
                        fontSize = style.resolvedSizeSp.sp,
                        fontWeight = when (style.resolvedWeight) {
                            MaxNativeFontWeight.Normal -> FontWeight.Normal
                            MaxNativeFontWeight.Medium -> FontWeight.Medium
                            MaxNativeFontWeight.Bold -> FontWeight.Bold
                        },
                        fontFamily = element.slotStyle?.let { fontResolver(it) ?: it.family?.composeFamily() ?: namedFamily(it.fontFamily) },
                        textAlign = when (element.slotStyle?.alignment) {
                            MaxNativeAlignment.Center -> TextAlign.Center
                            MaxNativeAlignment.End -> TextAlign.End
                            else -> TextAlign.Start
                        },
                    ), overflow = TextOverflow.Ellipsis, maxLines = style.maxLines)
                } else {
                    Box(position)
                }
            }
        }
    }
}

private fun namedFamily(name: String?): FontFamily? = when (name?.lowercase()) {
    "sans", "sans-serif", "sansserif" -> FontFamily.SansSerif
    "serif" -> FontFamily.Serif
    "monospace", "monospaced" -> FontFamily.Monospace
    "cursive" -> FontFamily.Cursive
    else -> null
}
