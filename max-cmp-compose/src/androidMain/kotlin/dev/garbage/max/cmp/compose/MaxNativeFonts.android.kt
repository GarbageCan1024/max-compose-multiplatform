package dev.garbage.max.cmp.compose

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.garbage.max.cmp.nativead.MaxNativeFontFamily
import dev.garbage.max.cmp.nativead.MaxNativeFontWeight
import dev.garbage.max.cmp.nativead.maxNativeFont

@Composable
public actual fun rememberMaxNativeFontFamily(family: FontFamily): MaxNativeFontFamily {
    val resolver = LocalFontFamilyResolver.current
    val regular = remember(resolver, family) { runCatching { resolver.resolve(family, FontWeight.Normal) }.getOrNull() }?.value as? Typeface
    val medium = remember(resolver, family) { runCatching { resolver.resolve(family, FontWeight.Medium) }.getOrNull() }?.value as? Typeface
    val bold = remember(resolver, family) { runCatching { resolver.resolve(family, FontWeight.Bold) }.getOrNull() }?.value as? Typeface
    return remember(family, regular, medium, bold) {
        ComposeNativeFontFamily(family, buildMap {
            regular?.let { put(MaxNativeFontWeight.Normal, maxNativeFont(it)) }
            medium?.let { put(MaxNativeFontWeight.Medium, maxNativeFont(it)) }
            bold?.let { put(MaxNativeFontWeight.Bold, maxNativeFont(it)) }
        })
    }
}
