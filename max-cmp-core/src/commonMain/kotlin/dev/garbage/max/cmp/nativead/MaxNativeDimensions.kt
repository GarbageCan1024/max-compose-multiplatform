package dev.garbage.max.cmp.nativead

/** Logical sizes; Wrap measures text with the renderer's font, Fill uses the available axis. */
public sealed interface MaxNativeDimension {
    public data object Wrap : MaxNativeDimension
    public data object Fill : MaxNativeDimension
    public data class Fixed(public val dp: Float) : MaxNativeDimension {
        init { require(dp.isFinite() && dp > 0f) }
    }
}

/** Padding or margin per edge in dp. Each value must be finite and nonnegative. */
public data class MaxNativeSpacing(
    public val left: Float = 0f, public val top: Float = 0f,
    public val right: Float = 0f, public val bottom: Float = 0f,
) {
    init { require(listOf(left, top, right, bottom).all { it.isFinite() && it >= 0f }) }
}

/** Fractional dimensions and spacing override matching integer values in [MaxNativeBox]. */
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

/** Requests a positive width in dp, including padding and excluding margins. */
public fun MaxNativeBox.width(dp: Float): MaxNativeBox = copy(dimensions = dimensions.copy(width = MaxNativeDimension.Fixed(dp)))

/** Requests a positive height in dp within the box's minimum and maximum bounds. */
public fun MaxNativeBox.height(dp: Float): MaxNativeBox = copy(dimensions = dimensions.copy(height = MaxNativeDimension.Fixed(dp)))

/** Measures the preferred width from content and padding before sharing excess row space. */
public fun MaxNativeBox.wrapContentWidth(): MaxNativeBox = copy(dimensions = dimensions.copy(width = MaxNativeDimension.Wrap))

/** Lets text height follow line wrapping and font metrics at the available width. */
public fun MaxNativeBox.wrapContentHeight(): MaxNativeBox = copy(dimensions = dimensions.copy(height = MaxNativeDimension.Wrap))

/** Uses available width, sharing it with flexible siblings in a row. */
public fun MaxNativeBox.fillMaxWidth(): MaxNativeBox = copy(dimensions = dimensions.copy(width = MaxNativeDimension.Fill))

/** Stretches to the available parent height, sharing remaining space in a bounded column. */
public fun MaxNativeBox.fillMaxHeight(): MaxNativeBox = copy(dimensions = dimensions.copy(height = MaxNativeDimension.Fill))

/** Sets equal inner spacing on all four edges in dp. */
public fun MaxNativeBox.padding(all: Float): MaxNativeBox = padding(MaxNativeSpacing(all, all, all, all))

/** Replaces the box's inner spacing with per-edge values in dp. */
public fun MaxNativeBox.padding(value: MaxNativeSpacing): MaxNativeBox = copy(dimensions = dimensions.copy(padding = value))

/** Reserves outer spacing beyond the background and border. */
public fun MaxNativeBox.margin(value: MaxNativeSpacing): MaxNativeBox = copy(dimensions = dimensions.copy(margin = value))

/** Claims a share of remaining row width or column height, taking priority over a fixed main-axis size. */
public fun MaxNativeBox.weight(value: Float): MaxNativeBox = copy(dimensions = dimensions.copy(weight = value))

/** Rounds the box decoration in dp. Use [clipRounded] to also clip the contents. */
public fun MaxNativeBox.cornerRadius(dp: Float): MaxNativeBox = copy(dimensions = dimensions.copy(cornerRadiusDp = dp))

/** Translates the placed box by [x] and [y] dp while preserving the space reserved by its parent. */
public fun MaxNativeBox.offset(x: Float = 0f, y: Float = 0f): MaxNativeBox = copy(offsetXDp = x, offsetYDp = y)

/** Higher values draw above lower ones inside [MaxNativeLayoutScope.box]. Keep interactive assets clear. */
public fun MaxNativeBox.zIndex(value: Float): MaxNativeBox = copy(zIndex = value)

/** Requests a native shadow with nonnegative elevation in dp. */
public fun MaxNativeBox.shadow(dp: Float): MaxNativeBox = copy(elevationDp = dp)

/** Draws a border of positive thickness in dp using a packed ARGB [color]. */
public fun MaxNativeBox.border(dp: Float, color: Int): MaxNativeBox = copy(border = MaxNativeBorder(1, color, dp))

/** Clips the box and its children to a rounded rectangle with a nonnegative radius in dp. */
public fun MaxNativeBox.clipRounded(dp: Float): MaxNativeBox = copy(clip = MaxNativeClip.Rounded(0, dp))

internal data class NativeInsets(val leftDp: Double, val topDp: Double, val rightDp: Double, val bottomDp: Double) {
    val horizontal get() = leftDp + rightDp
    val vertical get() = topDp + bottomDp
}
internal fun MaxNativeSpacing.native(): NativeInsets = NativeInsets(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())
internal fun MaxNativeInsets.native(): NativeInsets = NativeInsets(leftDp.toDouble(), topDp.toDouble(), rightDp.toDouble(), bottomDp.toDouble())

internal data class NativeWrapDimension(val widthDp: Double) : MaxNativeDimension
