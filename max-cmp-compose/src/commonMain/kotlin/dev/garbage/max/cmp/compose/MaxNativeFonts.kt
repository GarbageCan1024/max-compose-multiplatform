package dev.garbage.max.cmp.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import dev.garbage.max.cmp.nativead.MaxNativeFont
import dev.garbage.max.cmp.nativead.MaxNativeFontFamily
import dev.garbage.max.cmp.nativead.MaxNativeFontWeight
import dev.garbage.max.cmp.nativead.MaxNativeSystemFont

/** Resolves a Compose family for MAX's native views, including resource-backed font weights. */
@Composable
public expect fun rememberMaxNativeFontFamily(family: FontFamily): MaxNativeFontFamily

internal class ComposeNativeFontFamily(
    val compose: FontFamily,
    private val faces: Map<MaxNativeFontWeight, MaxNativeFont>,
) : MaxNativeFontFamily {
    override val system: MaxNativeSystemFont get() = when (compose) {
        FontFamily.Serif -> MaxNativeSystemFont.Serif
        FontFamily.Monospace -> MaxNativeSystemFont.Monospace
        FontFamily.SansSerif -> MaxNativeSystemFont.SansSerif
        else -> MaxNativeSystemFont.Default
    }
    override fun face(weight: MaxNativeFontWeight): MaxNativeFont? = faces[weight]
}

internal fun MaxNativeFontFamily.composeFamily(): FontFamily = (this as? ComposeNativeFontFamily)?.compose ?: when (system) {
    MaxNativeSystemFont.Serif -> FontFamily.Serif
    MaxNativeSystemFont.Monospace -> FontFamily.Monospace
    MaxNativeSystemFont.SansSerif -> FontFamily.SansSerif
    MaxNativeSystemFont.Default -> FontFamily.Default
}
