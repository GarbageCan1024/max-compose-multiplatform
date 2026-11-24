package dev.garbage.max.cmp.nativead

/** Logical sizes; Wrap measures text with the renderer's font, Fill uses the available axis. */
public sealed interface MaxNativeDimension {
    public data object Wrap : MaxNativeDimension
    public data object Fill : MaxNativeDimension
    public data class Fixed(public val dp: Float) : MaxNativeDimension {
        init { require(dp.isFinite() && dp > 0f) }
    }
}

public data class MaxNativeSpacing(
    public val left: Float = 0f, public val top: Float = 0f,
    public val right: Float = 0f, public val bottom: Float = 0f,
) {
    init { require(listOf(left, top, right, bottom).all { it.isFinite() && it >= 0f }) }
}

/** Optional precise values override the original integer geometry without breaking existing layouts. */
public data class MaxNativeDimensions(
    public val width: MaxNativeDimension? = null,
    public val height: MaxNativeDimension? = null,
    public val minWidthDp: Float? = null,
    public val maxWidthDp: Float? = null,
    public val minHeightDp: Float? = null,
    public val maxHeightDp: Float? = null,
    public val padding: MaxNativeSpacing? = null,
    public val margin: MaxNativeSpacing? = null,
    public val weight: Float? = null,
    public val cornerRadiusDp: Float? = null,
) {
    init {
        require(listOfNotNull(minWidthDp, maxWidthDp, minHeightDp, maxHeightDp, cornerRadiusDp).all { it.isFinite() && it >= 0f })
        require(maxWidthDp == null || maxWidthDp > 0f && maxWidthDp >= (minWidthDp ?: 0f))
        require(maxHeightDp == null || maxHeightDp > 0f && maxHeightDp >= (minHeightDp ?: 0f))
        require(weight == null || weight.isFinite() && weight > 0f)
    }
}

public fun MaxNativeBox.width(dp: Float): MaxNativeBox = copy(dimensions = dimensions.copy(width = MaxNativeDimension.Fixed(dp)))
public fun MaxNativeBox.height(dp: Float): MaxNativeBox = copy(dimensions = dimensions.copy(height = MaxNativeDimension.Fixed(dp)))
public fun MaxNativeBox.wrapContentWidth(): MaxNativeBox = copy(dimensions = dimensions.copy(width = MaxNativeDimension.Wrap))
public fun MaxNativeBox.wrapContentHeight(): MaxNativeBox = copy(dimensions = dimensions.copy(height = MaxNativeDimension.Wrap))
public fun MaxNativeBox.fillMaxWidth(): MaxNativeBox = copy(dimensions = dimensions.copy(width = MaxNativeDimension.Fill))
public fun MaxNativeBox.fillMaxHeight(): MaxNativeBox = copy(dimensions = dimensions.copy(height = MaxNativeDimension.Fill))
public fun MaxNativeBox.padding(all: Float): MaxNativeBox = padding(MaxNativeSpacing(all, all, all, all))
public fun MaxNativeBox.padding(value: MaxNativeSpacing): MaxNativeBox = copy(dimensions = dimensions.copy(padding = value))
public fun MaxNativeBox.margin(value: MaxNativeSpacing): MaxNativeBox = copy(dimensions = dimensions.copy(margin = value))
public fun MaxNativeBox.weight(value: Float): MaxNativeBox = copy(dimensions = dimensions.copy(weight = value))
public fun MaxNativeBox.cornerRadius(dp: Float): MaxNativeBox = copy(dimensions = dimensions.copy(cornerRadiusDp = dp))
public fun MaxNativeBox.offset(x: Float = 0f, y: Float = 0f): MaxNativeBox = copy(offsetXDp = x, offsetYDp = y)
public fun MaxNativeBox.zIndex(value: Float): MaxNativeBox = copy(zIndex = value)
public fun MaxNativeBox.shadow(dp: Float): MaxNativeBox = copy(elevationDp = dp)
public fun MaxNativeBox.border(dp: Float, color: Int): MaxNativeBox = copy(border = MaxNativeBorder(1, color, dp))
public fun MaxNativeBox.clipRounded(dp: Float): MaxNativeBox = copy(clip = MaxNativeClip.Rounded(0, dp))

internal data class NativeInsets(val leftDp: Double, val topDp: Double, val rightDp: Double, val bottomDp: Double) {
    val horizontal get() = leftDp + rightDp
    val vertical get() = topDp + bottomDp
}
internal fun MaxNativeSpacing.native(): NativeInsets = NativeInsets(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())
internal fun MaxNativeInsets.native(): NativeInsets = NativeInsets(leftDp.toDouble(), topDp.toDouble(), rightDp.toDouble(), bottomDp.toDouble())

internal data class NativeWrapDimension(val widthDp: Double) : MaxNativeDimension
