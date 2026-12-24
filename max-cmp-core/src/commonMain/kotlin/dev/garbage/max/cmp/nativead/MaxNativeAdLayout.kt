package dev.garbage.max.cmp.nativead

/**
 * One MAX asset to bind to a native view. Each asset may appear once in a layout.
 * Keep the interactive privacy control in [PrivacyOptions] exposed to taps.
 */
public enum class MaxNativeAsset {
    Title, Advertiser, Body, CallToAction, Icon, Media, StarRating, PrivacyOptions,
}

/**
 * Native text styling with a packed ARGB [color]. [fontSizeSp] overrides [sizeSp] and
 * [fontWeight] overrides [bold]. Use [wrapContentHeight] to accommodate scaled text.
 */
public data class MaxNativeTextStyle(
    public val sizeSp: Int = 14,
    public val color: Int = 0xff171717.toInt(),
    public val bold: Boolean = false,
    public val maxLines: Int = 1,
    public val fontSizeSp: Float? = null,
    public val fontWeight: MaxNativeFontWeight? = null,
) {
    public val resolvedSizeSp: Float get() = fontSizeSp ?: sizeSp.toFloat()
    public val resolvedWeight: MaxNativeFontWeight get() = fontWeight ?: if (bold) MaxNativeFontWeight.Bold else MaxNativeFontWeight.Normal
    init {
        require(resolvedSizeSp.isFinite() && resolvedSizeSp > 0)
        require(sizeSp > 0 && maxLines > 0) { "Text size and line count must be positive." }
    }
}

/** Weight requested from the native font family for a text asset or label. */
public enum class MaxNativeFontWeight { Normal, Medium, Bold }

/** Keep the original button label or convert all-capitals labels to sentence case. */
public enum class MaxNativeButtonTextCase { AsProvided, SentenceCase }

/**
 * Presentation of the native call-to-action button. [radiusDp] overrides [cornerRadiusDp].
 * Allow room for the creative's label after [horizontalPaddingDp] on each side.
 */
public data class MaxNativeButtonStyle(
    public val textStyle: MaxNativeTextStyle = MaxNativeTextStyle(color = 0xffffffff.toInt(), bold = true),
    public val backgroundColor: Int = 0xff174ea6.toInt(),
    public val cornerRadiusDp: Int = 8,
    public val horizontalPaddingDp: Float = 12f,
    public val textCase: MaxNativeButtonTextCase = MaxNativeButtonTextCase.AsProvided,
    public val radiusDp: Float? = null,
) {
    init { require(radiusDp == null || radiusDp.isFinite() && radiusDp >= 0f); require(cornerRadiusDp >= 0 && horizontalPaddingDp.isFinite() && horizontalPaddingDp >= 0) }
}

/** Preserves mixed-case creative copy. Only all-capitals copy is normalized when explicitly requested. */
public fun MaxNativeButtonTextCase.applyTo(text: String): String {
    if (this == MaxNativeButtonTextCase.AsProvided || text.any { it.isLowerCase() }) return text
    val first = text.indexOfFirst { it.isLetter() }
    if (first < 0) return text
    return text.take(first) + text[first].uppercase() + text.drop(first + 1).lowercase()
}

/** Positions content within the space left over on the selected axis. */
public enum class MaxNativeAlignment { Start, Center, End }

/** Collapse removes an absent optional asset from measurement. ReserveSpace keeps its slot empty. */
public enum class MaxNativeMissingAsset { Collapse, ReserveSpace }

/** Icon scaling. Fit and Crop preserve aspect ratio. Fill stretches the icon to the slot bounds. */
public enum class MaxNativeImageScale { Fit, Crop, Fill }

/**
 * Per-asset presentation. Use [missingAsset] to collapse an absent optional asset or keep
 * its space. Use [family] to supply weight-specific faces for native text.
 */
public data class MaxNativeSlotStyle(
    public val alignment: MaxNativeAlignment = MaxNativeAlignment.Start,
    public val fontFamily: String? = null,
    public val imageScale: MaxNativeImageScale = MaxNativeImageScale.Fit,
    public val missingAsset: MaxNativeMissingAsset = MaxNativeMissingAsset.Collapse,
    public val font: MaxNativeFont? = null,
    public val button: MaxNativeButtonStyle? = null,
    public val family: MaxNativeFontFamily? = null,
)

/** Font bytes supplied by the app, with the font's PostScript name for UIKit. */
public class MaxNativeFont private constructor(
    internal val data: ByteArray,
    public val postScriptName: String,
    internal val platformFace: Any?,
) {
    public constructor(bytes: ByteArray, postScriptName: String) : this(bytes.copyOf(), postScriptName, null) {
        require(bytes.isNotEmpty() && postScriptName.isNotBlank())
    }
    internal constructor(face: Any) : this(byteArrayOf(), "", face)
}

/** Nonnegative spacing in whole dp on each edge. Use [MaxNativeSpacing] for fractional values. */
public data class MaxNativeInsets(
    public val leftDp: Int = 0,
    public val topDp: Int = 0,
    public val rightDp: Int = 0,
    public val bottomDp: Int = 0,
) {
    init { require(minOf(leftDp, topDp, rightDp, bottomDp) >= 0) }
    internal val horizontal: Double get() = leftDp.toDouble() + rightDp
    internal val vertical: Double get() = topDp.toDouble() + bottomDp
}

/** Identifies a declaration error independently of the diagnostic message. */
public enum class MaxNativeLayoutIssueCode { DuplicateAsset, MissingTitle, MissingPrivacy, PrivacyTooSmall, AttributionCount }

/** One validation finding. [asset] is null for layout-wide issues such as the attribution count. */
public data class MaxNativeLayoutIssue(
    public val code: MaxNativeLayoutIssueCode,
    public val message: String,
    public val asset: MaxNativeAsset? = null,
)

/** Result of checking asset declarations. Use [MaxNativeAdLayout.preview] to check available space. */
public data class MaxNativeLayoutValidation(public val issues: List<MaxNativeLayoutIssue>) {
    public val isValid: Boolean get() = issues.isEmpty()
}

/** Bounds for a node's box, excluding its outer margin. */
public data class MaxNativeSize(
    public val minWidthDp: Int = 0,
    public val maxWidthDp: Int? = null,
    public val minHeightDp: Int = 0,
    public val maxHeightDp: Int? = null,
    public val aspectRatio: Double? = null,
) {
    init {
        require(minWidthDp >= 0 && minHeightDp >= 0)
        require(maxWidthDp == null || maxWidthDp > 0 && maxWidthDp >= minWidthDp)
        require(maxHeightDp == null || maxHeightDp > 0 && maxHeightDp >= minHeightDp)
        require(aspectRatio == null || aspectRatio.isFinite() && aspectRatio > 0)
    }
}

/** A positive-width stroke with a packed ARGB color. [thicknessDp] overrides [widthDp] for fractional widths. */
public data class MaxNativeBorder(public val widthDp: Int, public val color: Int, public val thicknessDp: Float? = null) {
    public val resolvedWidthDp: Float get() = thicknessDp ?: widthDp.toFloat()
    init { require(widthDp > 0 && resolvedWidthDp.isFinite() && resolvedWidthDp > 0f) }
}

/** Clips a box and its children. Circle uses the largest centered circle that fits the box. */
public sealed interface MaxNativeClip {
    public data object Bounds : MaxNativeClip
    public data class Rounded(public val radiusDp: Int, public val preciseRadiusDp: Float? = null) : MaxNativeClip {
        init { require(radiusDp >= 0 && (preciseRadiusDp == null || preciseRadiusDp.isFinite() && preciseRadiusDp >= 0f)) }
    }
    public data object Circle : MaxNativeClip
}

/**
 * Geometry and decoration of a group, asset or label. [margin] is outside the box.
 * [insets] replaces uniform [paddingDp]. Values in [dimensions] override their integer
 * counterparts. By default a flexible child shares row width and expands across a column.
 */
public data class MaxNativeBox(
    public val widthDp: Int? = null,
    public val weight: Int = 1,
    public val paddingDp: Int = 0,
    public val backgroundColor: Int? = null,
    public val cornerRadiusDp: Int = 0,
    public val insets: MaxNativeInsets? = null,
    public val margin: MaxNativeInsets = MaxNativeInsets(),
    public val size: MaxNativeSize = MaxNativeSize(),
    public val border: MaxNativeBorder? = null,
    public val opacity: Float = 1f,
    public val clip: MaxNativeClip? = null,
    public val dimensions: MaxNativeDimensions = MaxNativeDimensions(),
    public val offsetXDp: Float = 0f,
    public val offsetYDp: Float = 0f,
    public val zIndex: Float = 0f,
    public val elevationDp: Float = 0f,
) {
    internal val resolvedInsets: NativeInsets get() = dimensions.padding?.native() ?: (insets ?: MaxNativeInsets(paddingDp, paddingDp, paddingDp, paddingDp)).native()
    internal val resolvedMargin: NativeInsets get() = dimensions.margin?.native() ?: margin.native()
    internal val resolvedWidth: Double? get() = when (val width = dimensions.width) {
        is MaxNativeDimension.Fixed -> width.dp.toDouble()
        null -> widthDp?.toDouble()
        else -> null
    }
    internal val resolvedHeight: Double? get() = (dimensions.height as? MaxNativeDimension.Fixed)?.dp?.toDouble()
    internal val minWidth: Double get() = dimensions.minWidthDp?.toDouble() ?: size.minWidthDp.toDouble()
    internal val maxWidth: Double get() = dimensions.maxWidthDp?.toDouble() ?: size.maxWidthDp?.toDouble() ?: Double.POSITIVE_INFINITY
    internal val minHeight: Double get() = dimensions.minHeightDp?.toDouble() ?: size.minHeightDp.toDouble()
    internal val maxHeight: Double get() = dimensions.maxHeightDp?.toDouble() ?: size.maxHeightDp?.toDouble() ?: Double.POSITIVE_INFINITY
    internal val resolvedWeight: Double get() = dimensions.weight?.toDouble() ?: weight.toDouble()
    internal val resolvedRadius: Double get() = dimensions.cornerRadiusDp?.toDouble() ?: cornerRadiusDp.toDouble()
    init {
        require(widthDp == null || widthDp > 0 && widthDp >= size.minWidthDp &&
            (size.maxWidthDp == null || widthDp <= size.maxWidthDp)) { "Fixed width must fit the node constraints." }
        require(listOf(offsetXDp, offsetYDp, zIndex, elevationDp).all { it.isFinite() } && elevationDp >= 0f)
        require(minWidth <= maxWidth && minHeight <= maxHeight)
        require(resolvedWidth == null || resolvedWidth!! in minWidth..maxWidth)
        require(opacity in 0f..1f)
        require(weight > 0 && paddingDp >= 0 && cornerRadiusDp >= 0) { "Invalid native layout box." }
    }
}

/** Immutable native layout declaration. Build one with [maxNativeAdLayout]. */
public class MaxNativeAdLayout internal constructor(internal val root: NativeGroup) {
    public val validation: MaxNativeLayoutValidation = validateNativeLayout(root)
}

/** Restricts implicit layout calls to the innermost group in [maxNativeAdLayout]. */
@DslMarker
public annotation class MaxNativeLayoutDsl

/**
 * Declares a native view hierarchy with [row], [column] and [box]. Use [asset] for MAX
 * content, [attribution] for the localized ad label and [text] for static host copy.
 * Place interactive host controls outside the ad so MAX can receive taps.
 */
@MaxNativeLayoutDsl
public class MaxNativeLayoutScope internal constructor() {
    private val children = mutableListOf<NativeNode>()

    /** Places children horizontally and distributes remaining width among flexible children. */
    public fun row(
        gapDp: Int = 0,
        box: MaxNativeBox = MaxNativeBox(),
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        group(horizontal = true, gapDp, box, content)
    }

    /** Places children vertically, separated by [gapDp] between adjacent children. */
    public fun column(
        gapDp: Int = 0,
        box: MaxNativeBox = MaxNativeBox(),
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        group(horizontal = false, gapDp, box, content)
    }

    /** Aligns children vertically within the row and aligns the group within unused width. */
    public fun row(
        verticalAlignment: MaxNativeAlignment,
        gapDp: Int = 0,
        box: MaxNativeBox = MaxNativeBox(),
        horizontalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        val group = MaxNativeLayoutScope().apply(content).build(horizontal = true, gapDp, box)
        children += group.copy(verticalAlignment = verticalAlignment, horizontalAlignment = horizontalAlignment)
    }

    /** Aligns children horizontally within the column and aligns the group within unused height. */
    public fun column(
        horizontalAlignment: MaxNativeAlignment,
        gapDp: Int = 0,
        box: MaxNativeBox = MaxNativeBox(),
        verticalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        val group = MaxNativeLayoutScope().apply(content).build(horizontal = false, gapDp, box)
        children += group.copy(horizontalAlignment = horizontalAlignment, verticalAlignment = verticalAlignment)
    }

    /** Lays out a row with a nonnegative, fractional gap in dp. */
    public fun row(
        gapDp: Float, box: MaxNativeBox = MaxNativeBox(),
        horizontalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        verticalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        require(gapDp.isFinite() && gapDp >= 0f)
        children += MaxNativeLayoutScope().apply(content).build(true, 0, box).copy(
            gapDp = gapDp.toDouble(), horizontalAlignment = horizontalAlignment, verticalAlignment = verticalAlignment)
    }

    /** Lays out a column with a nonnegative, fractional gap in dp. */
    public fun column(
        gapDp: Float, box: MaxNativeBox = MaxNativeBox(),
        horizontalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        verticalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        require(gapDp.isFinite() && gapDp >= 0f)
        children += MaxNativeLayoutScope().apply(content).build(false, 0, box).copy(
            gapDp = gapDp.toDouble(), horizontalAlignment = horizontalAlignment, verticalAlignment = verticalAlignment)
    }

    /**
     * Declares an SDK-owned slot. A media slot without a height uses the ad's aspect ratio
     * when supplied. Optional assets with no value are removed before layout.
     */
    public fun asset(
        asset: MaxNativeAsset,
        heightDp: Int? = null,
        box: MaxNativeBox = defaultBox(asset),
        textStyle: MaxNativeTextStyle = defaultText(asset),
    ) {
        asset(asset, MaxNativeSlotStyle(), heightDp, box, textStyle)
    }

    /**
     * Declares an asset with custom [style]. Set [MaxNativeSlotStyle.missingAsset] to
     * [MaxNativeMissingAsset.ReserveSpace] to preserve the slot when an optional asset is absent.
     */
    public fun asset(
        asset: MaxNativeAsset,
        style: MaxNativeSlotStyle,
        heightDp: Int? = null,
        box: MaxNativeBox = defaultBox(asset),
        textStyle: MaxNativeTextStyle = defaultText(asset),
    ) {
        require(heightDp == null || heightDp > 0) { "Asset height must be positive." }
        children += NativeAsset(asset, heightDp, box, textStyle, style)
    }

    /**
     * Binds [MaxNativeAsset.CallToAction] as a centered native button with MAX click handling.
     * A custom [box] supplies its own background and corner radius.
     */
    public fun callToAction(
        style: MaxNativeButtonStyle = MaxNativeButtonStyle(),
        heightDp: Int = 48,
        box: MaxNativeBox = MaxNativeBox(backgroundColor = style.backgroundColor, cornerRadiusDp = style.cornerRadiusDp, dimensions = MaxNativeDimensions(cornerRadiusDp = style.radiusDp)),
    ) {
        asset(MaxNativeAsset.CallToAction, MaxNativeSlotStyle(alignment = MaxNativeAlignment.Center, button = style),
            heightDp, box, style.textStyle)
    }

    /**
     * Stacks children by increasing z-index, using declaration order for ties. Keep the title,
     * attribution, privacy control and action button unobstructed.
     */
    public fun box(
        box: MaxNativeBox = MaxNativeBox(),
        horizontalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        verticalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        val group = MaxNativeLayoutScope().apply(content).build(horizontal = false, gapDp = 0, box)
        children += group.copy(overlay = true, horizontalAlignment = horizontalAlignment, verticalAlignment = verticalAlignment)
    }

    /** Reserves a positive height in dp without creating a bound asset. */
    public fun spacer(heightDp: Int, box: MaxNativeBox = MaxNativeBox()) {
        require(heightDp > 0)
        children += NativeSpacer(heightDp, box)
    }

    /** Host-supplied static text. It is never bound as an ad asset. */
    public fun text(
        text: String,
        heightDp: Int,
        box: MaxNativeBox = MaxNativeBox(),
        textStyle: MaxNativeTextStyle = MaxNativeTextStyle(),
        style: MaxNativeSlotStyle = MaxNativeSlotStyle(),
    ) {
        require(text.isNotBlank() && heightDp > 0)
        children += NativeAttribution(text, heightDp, box, textStyle, style, isAttribution = false)
    }

    /** Places static text that wraps to its measured height by default. Use [attribution] for the ad label. */
    public fun text(
        text: String,
        box: MaxNativeBox = MaxNativeBox().wrapContentHeight(),
        textStyle: MaxNativeTextStyle = MaxNativeTextStyle(),
        style: MaxNativeSlotStyle = MaxNativeSlotStyle(),
    ) { text(text, 1, box, textStyle, style) }

    /** Localized ad attribution. The layout must include exactly one attribution. */
    public fun attribution(
        text: String = "Ad",
        heightDp: Int = 18,
        box: MaxNativeBox = MaxNativeBox(),
        textStyle: MaxNativeTextStyle = MaxNativeTextStyle(sizeSp = 11, bold = true),
    ) {
        require(text.isNotBlank() && heightDp > 0) { "Ad attribution needs visible text and positive height." }
        children += NativeAttribution(text, heightDp, box, textStyle)
    }

    private fun group(
        horizontal: Boolean,
        gapDp: Int,
        box: MaxNativeBox,
        content: MaxNativeLayoutScope.() -> Unit,
    ) {
        children += MaxNativeLayoutScope().apply(content).build(horizontal, gapDp, box)
    }

    internal fun build(horizontal: Boolean, gapDp: Int, box: MaxNativeBox, allowEmpty: Boolean = false): NativeGroup {
        require(gapDp >= 0 && (allowEmpty || children.isNotEmpty())) { "A native layout group needs children and a nonnegative gap." }
        return NativeGroup(children.toList(), horizontal, gapDp.toDouble(), box)
    }
}

/**
 * Builds a vertical Native layout for manual MAX binding. Declare each asset at most once.
 * Include a title, exactly one localized attribution and a privacy slot with at least 32 × 32 dp
 * of clear space. Check the intended width and sample assets with [preview].
 *
 * ```kotlin
 * val layout = maxNativeAdLayout {
 *     row(gapDp = 8) {
 *         attribution("Ad")
 *         asset(MaxNativeAsset.PrivacyOptions)
 *     }
 *     asset(MaxNativeAsset.Title, box = MaxNativeBox().wrapContentHeight())
 *     asset(MaxNativeAsset.Media)
 *     callToAction(MaxNativeButtonStyle(cornerRadiusDp = 12))
 * }
 * ```
 *
 * @throws IllegalArgumentException if a declaration is invalid. Use [validateMaxNativeAdLayout]
 * to collect binding issues before building a layout.
 */
public fun maxNativeAdLayout(
    gapDp: Int = 6,
    box: MaxNativeBox = MaxNativeBox(paddingDp = 12, backgroundColor = 0xffffffff.toInt()),
    content: MaxNativeLayoutScope.() -> Unit,
): MaxNativeAdLayout {
    val root = MaxNativeLayoutScope().apply(content).build(horizontal = false, gapDp, box)
    val layout = MaxNativeAdLayout(root)
    require(layout.validation.isValid) { layout.validation.issues.joinToString(" ") { it.message } }
    return layout
}

/** Builds a validated vertical layout with a finite, nonnegative fractional gap in dp. */
public fun maxNativeAdLayout(
    gapDp: Float,
    box: MaxNativeBox = MaxNativeBox(paddingDp = 12, backgroundColor = 0xffffffff.toInt()),
    content: MaxNativeLayoutScope.() -> Unit,
): MaxNativeAdLayout {
    require(gapDp.isFinite() && gapDp >= 0f)
    val root = MaxNativeLayoutScope().apply(content).build(false, 0, box).copy(gapDp = gapDp.toDouble())
    return MaxNativeAdLayout(root).also { layout ->
        require(layout.validation.isValid) { layout.validation.issues.joinToString(" ") { it.message } }
    }
}

/**
 * Reports duplicate assets, missing title or privacy control, undersized privacy slots and
 * invalid attribution counts without initializing MAX. Sizing arguments are still validated
 * as nodes are created. Use [MaxNativeAdLayout.preview] to check the measured result.
 */
public fun validateMaxNativeAdLayout(
    content: MaxNativeLayoutScope.() -> Unit,
): MaxNativeLayoutValidation = validateNativeLayout(
    MaxNativeLayoutScope().apply(content).build(horizontal = false, gapDp = 0, box = MaxNativeBox(), allowEmpty = true),
)

private fun validateNativeLayout(root: NativeGroup): MaxNativeLayoutValidation {
    val seen = mutableSetOf<MaxNativeAsset>()
    val issues = mutableListOf<MaxNativeLayoutIssue>()
    var attributions = 0
    fun checkNode(node: NativeNode) {
        when (node) {
            is NativeGroup -> node.children.forEach(::checkNode)
            is NativeAsset -> {
                if (!seen.add(node.asset)) {
                    issues += MaxNativeLayoutIssue(MaxNativeLayoutIssueCode.DuplicateAsset, "Duplicate native asset slot: ${node.asset}.", node.asset)
                }
                if (node.asset == MaxNativeAsset.PrivacyOptions &&
                    ((node.heightDp ?: privacySizeDp) < privacySizeDp ||
                        node.box.widthDp?.toLong()?.let { it < privacySizeDp + node.box.resolvedInsets.horizontal } == true)
                ) {
                    issues += MaxNativeLayoutIssue(MaxNativeLayoutIssueCode.PrivacyTooSmall, "The privacy slot needs at least 32 dp clear width and height.", node.asset)
                }
            }
            is NativeAttribution -> if (node.isAttribution) attributions++
            is NativeSpacer, is NativeDecoration -> Unit
        }
    }
    checkNode(root)
    if (MaxNativeAsset.Title !in seen) {
        issues += MaxNativeLayoutIssue(MaxNativeLayoutIssueCode.MissingTitle, "A native layout requires a title.")
    }
    if (MaxNativeAsset.PrivacyOptions !in seen) {
        issues += MaxNativeLayoutIssue(MaxNativeLayoutIssueCode.MissingPrivacy, "A native layout requires a privacy slot.")
    }
    if (attributions != 1) {
        issues += MaxNativeLayoutIssue(MaxNativeLayoutIssueCode.AttributionCount, "A native layout requires exactly one ad attribution.")
    }
    return MaxNativeLayoutValidation(issues.toList())
}

private fun defaultBox(asset: MaxNativeAsset): MaxNativeBox = when (asset) {
    MaxNativeAsset.Icon -> MaxNativeBox(widthDp = 40)
    MaxNativeAsset.PrivacyOptions -> MaxNativeBox(widthDp = privacySizeDp)
    else -> MaxNativeBox()
}

private fun defaultText(asset: MaxNativeAsset): MaxNativeTextStyle = when (asset) {
    MaxNativeAsset.Title -> MaxNativeTextStyle(sizeSp = 16, bold = true, maxLines = 2)
    MaxNativeAsset.Body -> MaxNativeTextStyle(maxLines = 2)
    MaxNativeAsset.Advertiser -> MaxNativeTextStyle(sizeSp = 12)
    MaxNativeAsset.CallToAction -> MaxNativeTextStyle(color = 0xff174ea6.toInt(), bold = true)
    else -> MaxNativeTextStyle()
}

internal const val privacySizeDp = 32

internal sealed interface NativeNode {
    val box: MaxNativeBox
}

internal data class NativeGroup(
    val children: List<NativeNode>,
    val horizontal: Boolean,
    val gapDp: Double,
    override val box: MaxNativeBox,
    val overlay: Boolean = false,
    val horizontalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
    val verticalAlignment: MaxNativeAlignment = MaxNativeAlignment.Start,
) : NativeNode

internal data class NativeAsset(
    val asset: MaxNativeAsset,
    val heightDp: Int?,
    override val box: MaxNativeBox,
    val textStyle: MaxNativeTextStyle,
    val style: MaxNativeSlotStyle,
    val reserved: Boolean = false,
) : NativeNode

internal data class NativeAttribution(
    val text: String,
    val heightDp: Int,
    override val box: MaxNativeBox,
    val textStyle: MaxNativeTextStyle,
    val style: MaxNativeSlotStyle = MaxNativeSlotStyle(),
    val isAttribution: Boolean = true,
) : NativeNode

internal data class NativeSpacer(val heightDp: Int, override val box: MaxNativeBox) : NativeNode
