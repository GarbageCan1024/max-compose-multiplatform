package dev.garbage.max.cmp.nativead

import dev.garbage.max.cmp.MaxNativeInfo
import dev.garbage.max.cmp.MaxNativeLease
import dev.garbage.max.cmp.MaxPlatformViewApi

/** Returns measured height in dp, or null when the layout cannot safely render at [widthDp]. */
@MaxPlatformViewApi
public fun MaxNativeLease.measureNativeLayoutHeight(layout: MaxNativeAdLayout, widthDp: Double): Double? =
    layout.measure(widthDp, creative.layoutAssets)?.height

/** Updated by a bound native view when its environment changes its measured content. */
public data class MaxNativeLayoutMeasurement(public val widthDp: Double, public val heightDp: Double)

/** Latest size from the bound native view. Initially null. Match its width to the current slot before use. */
@MaxPlatformViewApi
public val MaxNativeLease.nativeLayoutMeasurements: kotlinx.coroutines.flow.StateFlow<MaxNativeLayoutMeasurement?>
    get() = nativeSize

/** Measured text bounds in dp before the layout adds button padding. */
public data class MaxNativeTextSize(public val widthDp: Double, public val heightDp: Double)

/** Measures styled text within a width in dp using the renderer's font and line limits. */
public fun interface MaxNativeTextMeasurer {
    public fun measure(text: String, style: MaxNativeTextStyle, options: MaxNativeSlotStyle, widthDp: Double): MaxNativeTextSize
}

internal data class NativeLayoutAssets(
    val available: Set<MaxNativeAsset>,
    val mediaAspectRatio: Double?,
    val text: Map<MaxNativeAsset, String> = emptyMap(),
    val textMeasurer: MaxNativeTextMeasurer? = null,
)

internal fun nativeLayoutAssets(info: MaxNativeInfo, hasIcon: Boolean, hasMedia: Boolean): NativeLayoutAssets =
    NativeLayoutAssets(buildSet {
        add(MaxNativeAsset.Title)
        add(MaxNativeAsset.PrivacyOptions)
        if (!info.advertiser.isNullOrBlank()) add(MaxNativeAsset.Advertiser)
        if (!info.body.isNullOrBlank()) add(MaxNativeAsset.Body)
        if (!info.callToAction.isNullOrBlank()) add(MaxNativeAsset.CallToAction)
        if (info.starRating != null) add(MaxNativeAsset.StarRating)
        if (hasIcon) add(MaxNativeAsset.Icon)
        if (hasMedia) add(MaxNativeAsset.Media)
    }, info.mediaAspectRatio, mapOf(
        MaxNativeAsset.Title to info.title.orEmpty(), MaxNativeAsset.Body to info.body.orEmpty(),
        MaxNativeAsset.Advertiser to info.advertiser.orEmpty(), MaxNativeAsset.CallToAction to info.callToAction.orEmpty(),
    ), MaxNativeTextMeasurer(::measurePlatformNativeText))

internal data class NativeRect(val x: Double, val y: Double, val width: Double, val height: Double)
internal data class PlacedNativeNode(
    val node: NativeNode,
    val bounds: NativeRect,
    val opacity: Float = 1f,
    val clips: List<MaxNativePreviewClip> = emptyList(),
)
internal data class NativeLayoutMeasure(val height: Double, val nodes: List<PlacedNativeNode>)

private const val touchOpacityThreshold = 0.01f
private const val geometryTolerance = 0.00001

private fun NativeRect.fitsIn(widthDp: Double, heightDp: Double): Boolean {
    return width > 0 && height > 0 && x >= -geometryTolerance && y >= -geometryTolerance &&
        x + width <= widthDp + geometryTolerance && y + height <= heightDp + geometryTolerance
}

private fun PlacedNativeNode.hasVisibleContent(): Boolean {
    val text = when (val target = node) {
        is NativeAttribution -> target.textStyle
        is NativeAsset -> {
            if (target.asset == MaxNativeAsset.CallToAction &&
                bounds.width <= 2.0 * (target.style.button?.horizontalPaddingDp ?: 0f)) return false
            target.textStyle.takeIf { target.asset in textAssets }
        }
        else -> null
    }
    val alpha = if (text == null) 1f else (text.color ushr 24) / 255f
    return opacity * alpha > touchOpacityThreshold
}

internal fun MaxNativeAdLayout.measure(widthDp: Double, assets: NativeLayoutAssets): NativeLayoutMeasure? {
    if (!widthDp.isFinite() || widthDp <= 0) return null
    val availableRoot = root.withAssets(assets.available)?.resolveMainAxisClaims()?.resolveWrapWidths(assets) ?: return null
    if (!availableRoot.fitsFixedWidths()) return null
    val width = availableRoot.fitWidth(widthDp)
    if (width > widthDp || width < availableRoot.minimumWidth()) return null
    val nodes = mutableListOf<PlacedNativeNode>()
    val height = availableRoot.place((widthDp - width) / 2, 0.0, width, assets, nodes)
    if (!height.isFinite()) return null
    // An overlay may cover media, but never a required or interactive text target.
    for ((index, placed) in nodes.withIndex()) {
        val node = placed.node
        val protected = node is NativeAttribution && node.isAttribution || node is NativeAsset && node.asset in protectedAssets
        if (protected && (!placed.hasVisibleContent() || !placed.bounds.fitsIn(widthDp, height) ||
                placed.clips.any { !it.includes(placed.bounds) } ||
                nodes.drop(index + 1).any { it.opacity > 0f && placed.bounds.overlaps(it.bounds) })
        ) return null
    }
    return NativeLayoutMeasure(height, nodes.filter { it.opacity > 0f })
}

private fun NativeNode.withAssets(assets: Set<MaxNativeAsset>): NativeNode? = when (this) {
    is NativeGroup -> children.mapNotNull { it.withAssets(assets) }.takeIf { it.isNotEmpty() }?.let { copy(children = it) }
    is NativeAsset -> when {
        asset in assets || asset == MaxNativeAsset.Title || asset == MaxNativeAsset.PrivacyOptions -> this
        style.missingAsset == MaxNativeMissingAsset.ReserveSpace -> copy(reserved = true)
        else -> null
    }
    is NativeAttribution, is NativeSpacer -> this
    is NativeDecoration -> error("Unexpected layout decoration.")
}

/** Explicit weights own the main axis, including when a fixed size was also declared. */
private fun NativeNode.resolveMainAxisClaims(): NativeNode = if (this is NativeGroup) copy(children = children.map { original ->
    val child = original.resolveMainAxisClaims()
    if (overlay || child.box.dimensions.weight == null) child else child.withBox(
        if (horizontal) child.box.copy(widthDp = null, dimensions = child.box.dimensions.copy(width = MaxNativeDimension.Fill))
        else child.box.copy(dimensions = child.box.dimensions.copy(height = MaxNativeDimension.Fill)),
    )
}) else this

private fun NativeNode.withBox(box: MaxNativeBox): NativeNode = when (this) {
    is NativeGroup -> copy(box = box)
    is NativeAsset -> copy(box = box)
    is NativeAttribution -> copy(box = box)
    is NativeSpacer -> copy(box = box)
    is NativeDecoration -> copy(box = box)
}

private fun NativeNode.fitsFixedWidths(): Boolean =
    maximumWidth() >= minimumWidth() && (this !is NativeGroup || children.all(NativeNode::fitsFixedWidths))

private fun NativeNode.minimumWidth(): Double {
    val content = when (this) {
        is NativeGroup -> if (horizontal && !overlay) {
            children.sumOf(NativeNode::minimumWidth) + gapDp * (children.size - 1)
        } else {
            children.maxOf(NativeNode::minimumWidth)
        }

        is NativeAsset -> when (asset) {
            MaxNativeAsset.PrivacyOptions -> privacySizeDp.toDouble()
            MaxNativeAsset.Title, MaxNativeAsset.CallToAction -> 48.0
            else -> 1.0
        }

        is NativeAttribution -> 24.0
        is NativeSpacer -> 1.0
        is NativeDecoration -> error("Unexpected layout decoration.")
    }
    return box.resolvedMargin.horizontal + maxOf(box.resolvedWidth ?: 0.0, box.minWidth, content + box.resolvedInsets.horizontal)
}

private fun NativeNode.maximumWidth(): Double =
    (box.resolvedWidth ?: minOf(box.maxWidth, (box.dimensions.width as? NativeWrapDimension)?.widthDp ?: Double.POSITIVE_INFINITY)) + box.resolvedMargin.horizontal

private fun NativeNode.fitWidth(available: Double): Double = minOf(available, maximumWidth())

private fun NativeNode.place(
    x: Double,
    y: Double,
    width: Double,
    assets: NativeLayoutAssets,
    nodes: MutableList<PlacedNativeNode>,
    availableHeight: Double? = null,
    stretchHeight: Boolean = false,
): Double {
    val insets = box.resolvedInsets
    val boxWidth = width - box.resolvedMargin.horizontal
    val contentWidth = boxWidth - insets.horizontal
    val outerLeft = x + box.resolvedMargin.leftDp
    val outerTop = y + box.resolvedMargin.topDp
    val left = outerLeft + insets.leftDp
    val top = outerTop + insets.topDp
    val first = nodes.size
    val targetHeight = box.resolvedHeight ?: availableHeight?.takeIf { stretchHeight || box.dimensions.height == MaxNativeDimension.Fill }?.minus(box.resolvedMargin.vertical)
    val contentHeight = when {
        box.dimensions.height == MaxNativeDimension.Wrap && (this is NativeAttribution || this is NativeAsset && asset in textAssets) -> textSize(assets, contentWidth).heightDp
        else -> when (this) {
        is NativeGroup -> placeChildren(left, top, contentWidth, assets, nodes, ((targetHeight ?: box.minHeight) - insets.vertical).coerceAtLeast(0.0))
        is NativeAsset -> heightDp?.toDouble() ?: when (asset) {
            MaxNativeAsset.Title, MaxNativeAsset.Body -> 42.0
            MaxNativeAsset.Advertiser, MaxNativeAsset.StarRating -> 22.0
            MaxNativeAsset.CallToAction, MaxNativeAsset.Icon -> 40.0
            MaxNativeAsset.PrivacyOptions -> privacySizeDp.toDouble()
            MaxNativeAsset.Media -> {
                val ratio = assets.mediaAspectRatio?.takeIf { it.isFinite() && it > 0 } ?: (16.0 / 9.0)
                (contentWidth / ratio).coerceIn(1.0, 480.0)
            }
        }
        is NativeAttribution -> heightDp.toDouble()
        is NativeSpacer -> heightDp.toDouble()
        is NativeDecoration -> error("Unexpected layout decoration.")
    }
    }
    val naturalHeight = contentHeight + insets.vertical
    val ratioHeight = box.size.aspectRatio?.let { boxWidth / it } ?: 0.0
    val upper = box.maxHeight
    val minimum = if (this is NativeAsset && asset == MaxNativeAsset.PrivacyOptions) {
        privacySizeDp + insets.vertical
    } else if (this is NativeGroup) naturalHeight else insets.vertical + 1.0
    if (!naturalHeight.isFinite() || minimum > upper) return Double.NaN
    val height = maxOf(targetHeight ?: naturalHeight, ratioHeight, box.minHeight).coerceAtMost(upper)
    if (height < minimum) return Double.NaN
    val visible = this !is NativeAsset || !reserved
    val outerBounds = NativeRect(outerLeft, outerTop, boxWidth, height)
    val clip = box.clip?.region(outerBounds)
    if (visible && (box.backgroundColor != null || box.border != null || box.elevationDp > 0f)) {
        val decorationBounds = clip?.let { NativeRect(it.xDp, it.yDp, it.widthDp, it.heightDp) } ?: outerBounds
        val radius = clip?.radiusDp ?: box.resolvedRadius
        nodes.add(first, PlacedNativeNode(NativeDecoration(box, radius), decorationBounds))
    }
    if (visible && this !is NativeGroup && this !is NativeSpacer) {
        nodes += PlacedNativeNode(this, NativeRect(left, top, contentWidth, height - insets.vertical))
    }
    if (visible && (clip != null || box.opacity != 1f)) {
        for (index in first until nodes.size) {
            val placed = nodes[index]
            nodes[index] = placed.copy(
                opacity = placed.opacity * box.opacity,
                clips = if (clip != null) listOf(clip) + placed.clips else placed.clips,
            )
        }
    }
    if (box.offsetXDp != 0f || box.offsetYDp != 0f) {
        for (index in first until nodes.size) nodes[index] = nodes[index].translated(box.offsetXDp.toDouble(), box.offsetYDp.toDouble())
    }
    return height + box.resolvedMargin.vertical
}

private fun PlacedNativeNode.translated(dx: Double, dy: Double): PlacedNativeNode = copy(
    bounds = bounds.copy(x = bounds.x + dx, y = bounds.y + dy),
    clips = clips.map { it.copy(xDp = it.xDp + dx, yDp = it.yDp + dy) },
)

private fun NativeGroup.placeChildren(
    x: Double, y: Double, width: Double, assets: NativeLayoutAssets,
    nodes: MutableList<PlacedNativeNode>, targetHeight: Double,
): Double {
    if (overlay) {
        val groups = children.sortedBy { it.box.zIndex }.map { child ->
            val childWidth = child.fitWidth(width)
            val placed = mutableListOf<PlacedNativeNode>()
            val height = child.place(x + horizontalAlignment.offset(width - childWidth), y, childWidth, assets, placed, targetHeight.takeIf { it > 0 })
            if (!height.isFinite()) return Double.NaN
            height to placed
        }
        val height = maxOf(targetHeight, groups.maxOf { it.first })
        val ordered = children.sortedBy { it.box.zIndex }
        groups.forEachIndexed { index, (childHeight, placed) ->
            val child = ordered[index]
            if (child.box.dimensions.height == MaxNativeDimension.Fill && childHeight < height) {
                val childWidth = child.fitWidth(width)
                child.place(x + horizontalAlignment.offset(width - childWidth), y, childWidth, assets, nodes, height)
            } else nodes += placed.map { it.translated(0.0, verticalAlignment.offset(height - childHeight)) }
        }
        return height
    }
    if (!horizontal) {
        val measured = children.map { child ->
            val childWidth = child.fitWidth(width)
            val placed = mutableListOf<PlacedNativeNode>()
            val height = child.place(x + horizontalAlignment.offset(width - childWidth), y, childWidth, assets, placed)
            Triple(child, height, placed)
        }
        if (measured.any { !it.second.isFinite() }) return Double.NaN
        val gaps = gapDp * (children.size - 1)
        val natural = measured.sumOf { it.second } + gaps
        val weights = DoubleArray(children.size) { index ->
            val child = children[index]
            if (child.box.resolvedHeight != null) 0.0
            else child.box.dimensions.weight?.toDouble()
                ?: if (child.box.dimensions.height == MaxNativeDimension.Fill) 1.0 else 0.0
        }
        val stretch = targetHeight > 0.0 && weights.any { it > 0.0 }
        val heights = if (stretch) distributeMainAxis(
            targetHeight - gaps,
            DoubleArray(children.size) { measured[it].second }, weights,
            DoubleArray(children.size) { index ->
                val child = children[index]
                maxOf(child.box.minHeight, child.box.resolvedInsets.vertical +
                    if (child is NativeAsset && child.asset == MaxNativeAsset.PrivacyOptions) privacySizeDp.toDouble() else 1.0) + child.box.resolvedMargin.vertical
            },
            DoubleArray(children.size) { children[it].box.maxHeight + children[it].box.resolvedMargin.vertical },
            DoubleArray(children.size) { children[it].box.resolvedMargin.vertical },
        ) else DoubleArray(children.size) { measured[it].second }
        val used = heights.sum() + gaps
        if (!used.isFinite() || stretch && used > targetHeight + 0.001) return Double.NaN
        var dy = verticalAlignment.offset((targetHeight - used).coerceAtLeast(0.0))
        for ((index, item) in measured.withIndex()) {
            val (child, _, placed) = item
            if (stretch && weights[index] > 0.0) {
                val childWidth = child.fitWidth(width)
                val actual = child.place(x + horizontalAlignment.offset(width - childWidth), y + dy,
                    childWidth, assets, nodes, heights[index], stretchHeight = true)
                if (!actual.isFinite() || actual > heights[index] + 0.001) return Double.NaN
            } else nodes += placed.map { it.translated(0.0, dy) }
            dy += heights[index] + gapDp
        }
        return maxOf(targetHeight, if (stretch) used else natural)
    }

    val widths = rowWidths((width - gapDp * (children.size - 1)).coerceAtLeast(0.0))
    if (widths.any { !it.isFinite() } || widths.sum() + gapDp * (children.size - 1) > width + 0.001) return Double.NaN
    var childX = x + horizontalAlignment.offset(width - widths.sum() - gapDp * (children.size - 1))
    val origins = DoubleArray(children.size)
    val groups = children.mapIndexed { index, child ->
        origins[index] = childX
        val placed = mutableListOf<PlacedNativeNode>()
        val height = child.place(childX, y, widths[index], assets, placed, targetHeight.takeIf { it > 0 })
        childX += widths[index] + gapDp
        if (!height.isFinite()) return Double.NaN
        height to placed
    }
    val height = maxOf(targetHeight, groups.maxOf { it.first })
    groups.forEachIndexed { index, (childHeight, placed) ->
        val child = children[index]
        if (child.box.dimensions.height == MaxNativeDimension.Fill && childHeight < height) {
            child.place(origins[index], y, widths[index], assets, nodes, height)
        } else nodes += placed.map { it.translated(0.0, verticalAlignment.offset(height - childHeight)) }
    }
    return height
}

private fun NativeGroup.rowWidths(available: Double): DoubleArray {
    val weights = DoubleArray(children.size) { index ->
        val box = children[index].box
        when {
            box.resolvedWidth != null -> 0.0
            box.dimensions.weight != null -> box.resolvedWeight
            box.dimensions.width is NativeWrapDimension -> 0.0
            else -> box.resolvedWeight
        }
    }
    return distributeMainAxis(available,
        DoubleArray(children.size) { children[it].fitWidth(available) }, weights,
        DoubleArray(children.size) { children[it].minimumWidth() },
        DoubleArray(children.size) { index ->
            val child = children[index]
            if (weights[index] > 0.0) child.box.maxWidth + child.box.resolvedMargin.horizontal else child.maximumWidth()
        },
        DoubleArray(children.size) { children[it].box.resolvedMargin.horizontal },
    )
}

/** Measure non-weighted siblings first, then divide remaining content space from a zero base. */
private fun distributeMainAxis(
    available: Double, natural: DoubleArray, weights: DoubleArray,
    minimum: DoubleArray, maximum: DoubleArray, margins: DoubleArray,
): DoubleArray {
    if (minimum.indices.any { minimum[it] > maximum[it] }) return DoubleArray(natural.size) { Double.NaN }
    val result = natural.copyOf()
    val pending = weights.indices.filter { weights[it] > 0.0 }.toMutableList()
    var remaining = available - weights.indices.filter { weights[it] == 0.0 }.sumOf { result[it] } - pending.sumOf { margins[it] }
    while (pending.isNotEmpty()) {
        val total = pending.sumOf { weights[it] }
        fun share(index: Int) = remaining * weights[index] / total
        // Minimums first: a constrained sibling must not steal a required asset's space.
        val limited = pending.filter { share(it) < minimum[it] - margins[it] }.ifEmpty {
            pending.filter { share(it) > maximum[it] - margins[it] }
        }
        if (limited.isEmpty()) {
            pending.forEach { result[it] = share(it) + margins[it] }
            break
        }
        val allocations = limited.associateWith { index -> share(index).coerceIn(minimum[index] - margins[index], maximum[index] - margins[index]) }
        limited.forEach { index ->
            val content = allocations.getValue(index)
            result[index] = content + margins[index]
            remaining -= content
        }
        pending.removeAll(limited.toSet())
    }
    return result
}

/** Rendered beneath its group or asset and never participates in click binding. */
internal data class NativeDecoration(
    override val box: MaxNativeBox,
    val radiusDp: Double,
) : NativeNode

/** Absolute rounded rectangle used by preview and native renderers. A circle has equal sides. */
public data class MaxNativePreviewClip(
    public val xDp: Double,
    public val yDp: Double,
    public val widthDp: Double,
    public val heightDp: Double,
    public val radiusDp: Double,
)

private fun MaxNativeClip.region(rect: NativeRect): MaxNativePreviewClip {
    val edge = minOf(rect.width, rect.height)
    return when (this) {
        MaxNativeClip.Bounds -> MaxNativePreviewClip(rect.x, rect.y, rect.width, rect.height, 0.0)
        is MaxNativeClip.Rounded -> MaxNativePreviewClip(rect.x, rect.y, rect.width, rect.height, minOf(preciseRadiusDp?.toDouble() ?: radiusDp.toDouble(), edge / 2))
        MaxNativeClip.Circle -> MaxNativePreviewClip(rect.x + (rect.width - edge) / 2, rect.y + (rect.height - edge) / 2, edge, edge, edge / 2)
    }
}

private fun MaxNativePreviewClip.includes(rect: NativeRect): Boolean {
    val right = rect.x + rect.width
    val bottom = rect.y + rect.height
    return containsPoint(rect.x, rect.y) && containsPoint(right, rect.y) &&
        containsPoint(rect.x, bottom) && containsPoint(right, bottom)
}

private val protectedAssets = setOf(MaxNativeAsset.PrivacyOptions, MaxNativeAsset.CallToAction, MaxNativeAsset.Title)

private fun NativeRect.overlaps(other: NativeRect): Boolean =
    x + geometryTolerance < other.x + other.width && other.x + geometryTolerance < x + width &&
        y + geometryTolerance < other.y + other.height && other.y + geometryTolerance < y + height

private fun MaxNativeAlignment.offset(space: Double): Double = when (this) {
    MaxNativeAlignment.Start -> 0.0
    MaxNativeAlignment.Center -> space / 2.0
    MaxNativeAlignment.End -> space
}

/** A drawing element with absolute bounds in dp and the clipping regions inherited from its layout. */
public data class MaxNativePreviewElement(
    public val xDp: Double,
    public val yDp: Double,
    public val widthDp: Double,
    public val heightDp: Double,
    public val text: String?,
    public val textStyle: MaxNativeTextStyle?,
    public val background: Int?,
    public val cornerRadiusDp: Int,
    public val slotStyle: MaxNativeSlotStyle? = null,
    public val opacity: Float = 1f,
    public val border: MaxNativeBorder? = null,
    public val clips: List<MaxNativePreviewClip> = emptyList(),
    public val radiusDp: Double = cornerRadiusDp.toDouble(),
    public val elevationDp: Float = 0f,
)

/** Total measured height in dp and preview elements ordered from back to front. */
public data class MaxNativePreview(
    public val heightDp: Double,
    public val elements: List<MaxNativePreviewElement>,
)

/**
 * Measures mock assets without a MAX session or ad request. Omit optional asset keys to check
 * fallback spacing. Supply [textMeasurer] for font-specific metrics.
 *
 * @return Preview bounds and drawing elements, or null when the layout cannot fit safely.
 */
public fun MaxNativeAdLayout.preview(
    widthDp: Double,
    assets: Map<MaxNativeAsset, String> = MaxNativeAsset.entries.associateWith { it.name },
    mediaAspectRatio: Double? = null,
    textMeasurer: MaxNativeTextMeasurer? = null,
): MaxNativePreview? {
    val result = measure(widthDp, NativeLayoutAssets(assets.keys, mediaAspectRatio, assets, textMeasurer)) ?: return null
    val elements = result.nodes.map { (node, rect, opacity, clips) ->
        val text = when (node) {
            is NativeAsset -> assets[node.asset].orEmpty()
            is NativeAttribution -> node.text
            else -> null
        }
        val textStyle = when (node) {
            is NativeAsset -> node.textStyle
            is NativeAttribution -> node.textStyle
            else -> null
        }
        val background = when (node) {
            is NativeDecoration -> node.box.backgroundColor
            is NativeAsset -> if (node.asset in previewPlaceholderAssets) 0xffe8e8e8.toInt() else null
            else -> null
        }
        val slotStyle = when (node) {
            is NativeAsset -> node.style
            is NativeAttribution -> node.style
            else -> null
        }
        MaxNativePreviewElement(rect.x, rect.y, rect.width, rect.height, text, textStyle,
            background, (node as? NativeDecoration)?.radiusDp?.toInt() ?: node.box.cornerRadiusDp, slotStyle,
            opacity, (node as? NativeDecoration)?.box?.border, clips, (node as? NativeDecoration)?.radiusDp ?: node.box.resolvedRadius,
            if (node is NativeDecoration) node.box.elevationDp else 0f)
    }
    return MaxNativePreview(result.height, elements)
}

private val previewPlaceholderAssets = setOf(MaxNativeAsset.Icon, MaxNativeAsset.Media, MaxNativeAsset.PrivacyOptions)

internal fun MaxNativePreviewClip.containsPoint(x: Double, y: Double): Boolean {
    // Clamp in local coordinates. For a circle, adding a fractional origin before subtracting
    // the radius can reverse the two otherwise equal endpoints of the clamp interval.
    val localX = x - xDp
    val localY = y - yDp
    if (localX < -geometryTolerance || localY < -geometryTolerance ||
        localX > widthDp + geometryTolerance || localY > heightDp + geometryTolerance) return false
    val radius = radiusDp.coerceIn(0.0, minOf(widthDp, heightDp) / 2)
    val dx = localX - localX.coerceIn(radius, widthDp - radius)
    val dy = localY - localY.coerceIn(radius, heightDp - radius)
    return dx * dx + dy * dy <= radius * radius + geometryTolerance
}

/** Consume only a hit inside a bound asset's rectangle but outside its rendered clip. */
internal fun List<PlacedNativeNode>.clipsTouch(x: Double, y: Double): Boolean {
    val candidates = asReversed().filter { placed ->
        placed.node is NativeAsset && placed.bounds.let { x >= it.x && y >= it.y && x <= it.x + it.width && y <= it.y + it.height }
    }
    val target = candidates.firstOrNull() ?: return false
    return target.opacity <= touchOpacityThreshold || target.clips.any { !it.containsPoint(x, y) }
}

private val textAssets = setOf(MaxNativeAsset.Title, MaxNativeAsset.Body, MaxNativeAsset.Advertiser, MaxNativeAsset.CallToAction)

private fun NativeNode.textSize(assets: NativeLayoutAssets, width: Double): MaxNativeTextSize {
    val text = when (this) { is NativeAttribution -> text; is NativeAsset -> assets.text[asset].orEmpty(); else -> "" }
    val style = when (this) { is NativeAttribution -> textStyle; is NativeAsset -> textStyle; else -> MaxNativeTextStyle() }
    val options = when (this) { is NativeAttribution -> this.style; is NativeAsset -> this.style; else -> MaxNativeSlotStyle() }
    val padding = (options.button?.horizontalPaddingDp ?: 0f) * 2
    val copy = options.button?.textCase?.applyTo(text) ?: text
    val result = assets.textMeasurer?.measure(copy, style, options, (width - padding).coerceAtLeast(1.0)) ?: run {
        val natural = copy.length * style.resolvedSizeSp * 0.55
        MaxNativeTextSize(minOf(natural, width), kotlin.math.ceil(natural / width.coerceAtLeast(1.0)).coerceIn(1.0, style.maxLines.toDouble()) * style.resolvedSizeSp * 1.25)
    }
    return MaxNativeTextSize(result.widthDp + padding, result.heightDp)
}

private fun NativeNode.resolveWrapWidths(assets: NativeLayoutAssets): NativeNode {
    val node = if (this is NativeGroup) copy(children = children.map { it.resolveWrapWidths(assets) }) else this
    if (node.box.dimensions.width != MaxNativeDimension.Wrap) return node
    val wrapped = node.intrinsicWidth(assets) - node.box.resolvedMargin.horizontal
    val box = node.box.copy(dimensions = node.box.dimensions.copy(width = NativeWrapDimension(wrapped)))
    return when (node) {
        is NativeGroup -> node.copy(box = box)
        is NativeAsset -> node.copy(box = box)
        is NativeAttribution -> node.copy(box = box)
        is NativeSpacer -> node.copy(box = box)
        is NativeDecoration -> node.copy(box = box)
    }
}

private fun NativeNode.intrinsicWidth(assets: NativeLayoutAssets): Double {
    box.resolvedWidth?.let { return it + box.resolvedMargin.horizontal }
    (box.dimensions.width as? NativeWrapDimension)?.let { return it.widthDp + box.resolvedMargin.horizontal }
    val content = when (this) {
        is NativeGroup -> if (horizontal && !overlay) children.sumOf { it.intrinsicWidth(assets) } + gapDp * (children.size - 1)
            else children.maxOf { it.intrinsicWidth(assets) }
        is NativeAttribution -> textSize(assets, 100000.0).widthDp
        is NativeAsset -> if (asset in textAssets) textSize(assets, 100000.0).widthDp
            else if (asset == MaxNativeAsset.Icon) 40.0 else minimumWidth() - box.resolvedMargin.horizontal - box.resolvedInsets.horizontal
        is NativeSpacer -> 1.0
        is NativeDecoration -> error("Unexpected layout decoration.")
    }
    return maxOf(minimumWidth(), (content + box.resolvedInsets.horizontal).coerceIn(box.minWidth, box.maxWidth) + box.resolvedMargin.horizontal)
}

internal expect fun measurePlatformNativeText(text: String, style: MaxNativeTextStyle, options: MaxNativeSlotStyle, widthDp: Double): MaxNativeTextSize
