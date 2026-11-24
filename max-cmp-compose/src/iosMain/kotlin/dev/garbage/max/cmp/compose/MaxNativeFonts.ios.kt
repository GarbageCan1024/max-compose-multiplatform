@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
package dev.garbage.max.cmp.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.platform.LoadedFont
import dev.garbage.max.cmp.nativead.MaxNativeFontFamily
import dev.garbage.max.cmp.nativead.MaxNativeFontWeight
import dev.garbage.max.cmp.nativead.maxNativeFont

@Composable
public actual fun rememberMaxNativeFontFamily(family: FontFamily): MaxNativeFontFamily {
    val density = LocalDensity.current
    return remember(family, density) {
        val fonts = (family as? FontListFontFamily)?.fonts.orEmpty().filterIsInstance<LoadedFont>().filter { it.style == FontStyle.Normal }
        ComposeNativeFontFamily(family, buildMap {
            for ((weight, number) in listOf(MaxNativeFontWeight.Normal to 400, MaxNativeFontWeight.Medium to 500, MaxNativeFontWeight.Bold to 700)) {
                val font = fonts.firstOrNull { it.weight.weight == number }
                    ?: if (number <= 500) fonts.filter { it.weight.weight in number..500 }.minByOrNull { it.weight.weight }
                        ?: fonts.filter { it.weight.weight < number }.maxByOrNull { it.weight.weight }
                        ?: fonts.minByOrNull { it.weight.weight }
                    else fonts.filter { it.weight.weight >= number }.minByOrNull { it.weight.weight } ?: fonts.maxByOrNull { it.weight.weight }
                if (font != null) {
                    val face = runCatching {
                        val requested = font.variationSettings.settings.firstOrNull { it.axisName == "wght" }?.toVariationValue(density) ?: number.toFloat()
                        maxNativeFont(font.data, requested)
                    }.getOrNull()
                    if (face != null) put(weight, face)
                }
            }
        })
    }
}
