@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.garbage.max.cmp.nativead

import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANativeAdView
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANativeAdViewBinder
import kotlinx.cinterop.CValue
import platform.CoreGraphics.CGPoint
import platform.UIKit.UIEvent
import platform.UIKit.UIEdgeInsetsMake
import platform.UIKit.UIControlState
import platform.UIKit.contentEdgeInsets
import platform.UIKit.UIFontWeightRegular
import platform.UIKit.UIFontWeightMedium
import platform.UIKit.UIFontWeightBold
import kotlinx.cinterop.useContents
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.reinterpret
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGDataProviderCreateWithCFData
import platform.CoreGraphics.CGDataProviderRelease
import platform.CoreGraphics.CGFontCreateWithDataProvider
import platform.CoreGraphics.CGFontRelease
import platform.CoreText.CTFontManagerRegisterGraphicsFont
import platform.CoreGraphics.CGRectMake
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.NSTextAlignmentLeft
import platform.UIKit.NSTextAlignmentRight
import platform.QuartzCore.CAShapeLayer
import platform.UIKit.UIBezierPath
import platform.UIKit.UIButton
import platform.UIKit.UIButtonTypeSystem
import platform.UIKit.UIColor
import platform.UIKit.UIControlStateNormal
import platform.UIKit.*
import platform.CoreGraphics.CGSizeMake
import platform.CoreGraphics.CGFontCopyPostScriptName
import platform.CoreFoundation.CFStringGetCString
import platform.CoreFoundation.CFStringGetLength
import platform.CoreFoundation.CFStringGetMaximumSizeForEncoding
import platform.CoreFoundation.kCFStringEncodingUTF8
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.toKString
import platform.UIKit.UIImageView
import platform.UIKit.UILabel
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewContentMode

internal fun buildIosNativeLayout(
    layout: MaxNativeAdLayout,
    assets: NativeLayoutAssets,
    widthDp: Double,
    adapterContainer: UIView?,
    onMeasured: (Double, Double) -> Unit = { _, _ -> },
): MANativeAdView? {
    val measured = layout.measure(widthDp, assets) ?: return null
    val view = MANativeAdView()
    val content = IosNativeLayoutContent(layout, assets, measured, onMeasured)
    if (adapterContainer == null) {
        view.addSubview(content)
    } else {
        adapterContainer.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        adapterContainer.setFrame(view.bounds)
        adapterContainer.addSubview(content)
        view.addSubview(adapterContainer)
    }
    val binder = MANativeAdViewBinder { builder ->
        if (builder == null) return@MANativeAdViewBinder
        measured.nodes.forEachIndexed { index, placed ->
            val tag = content.elements[index].tag
            when ((placed.node as? NativeAsset)?.asset) {
                MaxNativeAsset.Title -> builder.titleLabelTag = tag
                MaxNativeAsset.Advertiser -> builder.advertiserLabelTag = tag
                MaxNativeAsset.Body -> builder.bodyLabelTag = tag
                MaxNativeAsset.CallToAction -> builder.callToActionButtonTag = tag
                MaxNativeAsset.Icon -> builder.iconImageViewTag = tag
                MaxNativeAsset.Media -> builder.mediaContentViewTag = tag
                MaxNativeAsset.StarRating -> builder.starRatingContentViewTag = tag
                MaxNativeAsset.PrivacyOptions -> builder.optionsContentViewTag = tag
                null -> Unit
            }
        }
    }
    view.bindViewsWithAdViewBinder(binder)
    return view
}

private class IosNativeLayoutContent(
    private val layout: MaxNativeAdLayout,
    private val assets: NativeLayoutAssets,
    measured: NativeLayoutMeasure,
    private val onMeasured: (Double, Double) -> Unit,
) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    val elements = measured.nodes.mapIndexed { index, placed ->
        makeView(placed.node).apply {
            tag = 10_001L + index
        }
    }

    init {
        autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        elements.forEach(::addSubview)
    }

    private val originalNodes = measured.nodes
    private var positions = measured.nodes
    private var contentSizeCheckPending = false

    override fun didMoveToWindow() {
        super.didMoveToWindow()
        if (window != null) scheduleContentSizeCheck()
    }

    override fun traitCollectionDidChange(previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if (previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory) scheduleContentSizeCheck()
    }

    private fun scheduleContentSizeCheck() {
        if (contentSizeCheckPending) return
        contentSizeCheckPending = true
        // UIKit propagates traits parent-first. Restyle and measure after descendants receive them.
        platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) {
            contentSizeCheckPending = false
            if (window != null) {
                originalNodes.forEachIndexed { index, placed ->
                    val style = when (val node = placed.node) {
                        is NativeAsset -> node.textStyle to node.style
                        is NativeAttribution -> node.textStyle to node.style
                        else -> null
                    }
                    if (style != null) {
                        val view = elements[index]
                        val label = view as? UILabel ?: (view as? UIButton)?.titleLabel
                        label?.styleText(style.first, style.second)
                    }
                }
                setNeedsLayout()
                layoutIfNeeded()
            }
        }
    }

    override fun hitTest(point: CValue<CGPoint>, withEvent: UIEvent?): UIView? {
        if (hidden || alpha < 0.01 || !userInteractionEnabled || !pointInside(point, withEvent)) return null
        val clipped = point.useContents { positions.clipsTouch(x, y) }
        return if (clipped) this else super.hitTest(point, withEvent)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        val (width, height) = bounds.useContents { size.width to size.height }
        val currentAssets = assets.copy(textMeasurer = MaxNativeTextMeasurer { text, style, options, available ->
            measureIosNativeText(text, style, options, available, traitCollection)
        })
        val measured = layout.measure(width, currentAssets)
        measured?.let { onMeasured(width, it.height) }
        positions = measured?.takeIf { it.height <= height + 0.5 }?.nodes.orEmpty()
        for ((index, view) in elements.withIndex()) {
            val placed = positions.getOrNull(index)
            val rect = placed?.bounds
            view.setFrame(if (rect == null) CGRectMake(0.0, 0.0, 0.0, 0.0)
            else CGRectMake(rect.x, rect.y, rect.width, rect.height))
            if (placed != null && rect != null) {
                view.alpha = placed.opacity.toDouble()
                var mask: CAShapeLayer? = null
                for (clip in placed.clips.asReversed()) {
                    val region = CGRectMake(clip.xDp - rect.x, clip.yDp - rect.y, clip.widthDp, clip.heightDp)
                    val prior = mask
                    mask = CAShapeLayer().apply {
                        frame = view.bounds
                        path = UIBezierPath.bezierPathWithRoundedRect(region, clip.radiusDp).CGPath
                        this.mask = prior
                    }
                }
                view.layer.mask = mask
            } else {
                view.layer.mask = null
            }
        }
    }

    private fun makeView(node: NativeNode): UIView = when (node) {
        is NativeAsset -> when (node.asset) {
            MaxNativeAsset.Title, MaxNativeAsset.Advertiser, MaxNativeAsset.Body ->
                UILabel().apply { styleText(node.textStyle, node.style) }
            MaxNativeAsset.CallToAction -> NativeCtaButton(node.style.button?.textCase ?: MaxNativeButtonTextCase.AsProvided).apply {
                node.style.button?.let { contentEdgeInsets = UIEdgeInsetsMake(0.0, it.horizontalPaddingDp.toDouble(), 0.0, it.horizontalPaddingDp.toDouble()) }
                titleLabel?.styleText(node.textStyle, node.style)
                setTitleColor(node.textStyle.color.uiColor(), UIControlStateNormal)
            }
            MaxNativeAsset.Icon -> UIImageView().apply {
                clipsToBounds = true
                contentMode = when (node.style.imageScale) {
                    MaxNativeImageScale.Fit -> UIViewContentMode.UIViewContentModeScaleAspectFit
                    MaxNativeImageScale.Crop -> UIViewContentMode.UIViewContentModeScaleAspectFill
                    MaxNativeImageScale.Fill -> UIViewContentMode.UIViewContentModeScaleToFill
                }
            }
            MaxNativeAsset.Media, MaxNativeAsset.StarRating, MaxNativeAsset.PrivacyOptions -> UIView()
        }
        is NativeAttribution -> UILabel().apply {
            text = node.text
            styleText(node.textStyle, node.style)
        }
        is NativeDecoration -> UIView().apply {
            userInteractionEnabled = false
            backgroundColor = node.box.backgroundColor?.uiColor()
            layer.cornerRadius = node.radiusDp
            if (node.box.elevationDp > 0f) {
                layer.shadowColor = UIColor.blackColor.CGColor
                layer.shadowOpacity = 0.22f
                layer.shadowRadius = node.box.elevationDp.toDouble()
                layer.shadowOffset = CGSizeMake(0.0, node.box.elevationDp / 2.0)
            }
            node.box.border?.let {
                layer.borderWidth = it.resolvedWidthDp.toDouble()
                layer.borderColor = it.color.uiColor().CGColor
            }
        }
        is NativeGroup, is NativeSpacer -> error("Groups should be resolved before view creation.")
    }

    private fun UILabel.styleText(style: MaxNativeTextStyle, options: MaxNativeSlotStyle) {
        textColor = style.color.uiColor()
        font = nativeUiFont(style, options, traitCollection)
        adjustsFontForContentSizeCategory = true
        textAlignment = when (options.alignment) {
            MaxNativeAlignment.Start -> NSTextAlignmentLeft
            MaxNativeAlignment.Center -> NSTextAlignmentCenter
            MaxNativeAlignment.End -> NSTextAlignmentRight
        }
        numberOfLines = style.maxLines.toLong()
    }
}

private fun Int.uiColor(): UIColor = UIColor.colorWithRed(
    red = (this ushr 16 and 255) / 255.0,
    green = (this ushr 8 and 255) / 255.0,
    blue = (this and 255) / 255.0,
    alpha = (this ushr 24) / 255.0,
)

internal fun MaxNativeFont.uiFont(size: Double): UIFont? {
    (platformFace as? UIFont)?.let { return it.fontWithSize(size) }
    UIFont.fontWithName(postScriptName, size)?.let { return it }
    val dataRef = data.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), data.size.toLong()) } ?: return null
    try {
        val provider = CGDataProviderCreateWithCFData(dataRef) ?: return null
        try {
            val font = CGFontCreateWithDataProvider(provider) ?: return null
            try {
                CTFontManagerRegisterGraphicsFont(font, null)
            } finally {
                CGFontRelease(font)
            }
        } finally {
            CGDataProviderRelease(provider)
        }
    } finally {
        CFRelease(dataRef)
    }
    return UIFont.fontWithName(postScriptName, size)
}

private class NativeCtaButton(private val textCase: MaxNativeButtonTextCase) : UIButton(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    override fun setTitle(title: String?, forState: UIControlState) {
        super.setTitle(title?.let(textCase::applyTo), forState)
    }
}

/** Wraps a UIKit typeface for use in the shared Native layout DSL. */
public fun maxNativeFont(font: UIFont): MaxNativeFont = MaxNativeFont(font)

/** Registers resource font bytes, discovering the PostScript name from the font itself. */
public fun maxNativeFont(bytes: ByteArray, weight: Float = 400f): MaxNativeFont? {
    if (bytes.isEmpty() || !weight.isFinite()) return null
    val name = bytes.usePinned { pinned ->
        val data = CFDataCreate(null, pinned.addressOf(0).reinterpret(), bytes.size.toLong()) ?: return@usePinned null
        try {
            val provider = CGDataProviderCreateWithCFData(data) ?: return@usePinned null
            try {
                val font = CGFontCreateWithDataProvider(provider) ?: return@usePinned null
                try {
                    val cfName = CGFontCopyPostScriptName(font) ?: return@usePinned null
                    try {
                        val value = memScoped {
                            val count = CFStringGetMaximumSizeForEncoding(CFStringGetLength(cfName), kCFStringEncodingUTF8) + 1
                            val buffer = allocArray<ByteVar>(count)
                            if (CFStringGetCString(cfName, buffer, count, kCFStringEncodingUTF8)) buffer.toKString() else null
                        }
                        CTFontManagerRegisterGraphicsFont(font, null)
                        value
                    } finally { CFRelease(cfName) }
                } finally { CGFontRelease(font) }
            } finally { CGDataProviderRelease(provider) }
        } finally { CFRelease(data) }
    } ?: return null
    if (UIFont.fontWithName(name, 1.0) == null) return null
    val trait = when { weight >= 700f -> UIFontWeightBold; weight >= 500f -> UIFontWeightMedium; else -> UIFontWeightRegular }
    val descriptor = UIFontDescriptor(fontAttributes = mapOf(UIFontDescriptorNameAttribute to name,
        UIFontDescriptorTraitsAttribute to mapOf(UIFontWeightTrait to trait)))
    return maxNativeFont(UIFont.fontWithDescriptor(descriptor, 1.0))
}

internal fun nativeUiFont(style: MaxNativeTextStyle, options: MaxNativeSlotStyle, traits: UITraitCollection? = null): UIFont =
    UIFontMetrics.defaultMetrics.scaledFontForFont(baseNativeUiFont(style, options), compatibleWithTraitCollection = traits)

private fun baseNativeUiFont(style: MaxNativeTextStyle, options: MaxNativeSlotStyle): UIFont {
    val size = style.resolvedSizeSp.toDouble()
    options.family?.face(style.resolvedWeight)?.uiFont(size)?.let { return it }
    options.font?.uiFont(size)?.let { return it }
    options.fontFamily?.let { UIFont.fontWithName(it, size) }?.let { return it }
    val weight = when (style.resolvedWeight) {
        MaxNativeFontWeight.Normal -> UIFontWeightRegular
        MaxNativeFontWeight.Medium -> UIFontWeightMedium
        MaxNativeFontWeight.Bold -> UIFontWeightBold
    }
    val font = UIFont.systemFontOfSize(size, weight)
    val design = when (options.family?.system ?: when (options.fontFamily?.lowercase()) {
        "serif" -> MaxNativeSystemFont.Serif
        "monospace", "monospaced" -> MaxNativeSystemFont.Monospace
        else -> MaxNativeSystemFont.Default
    }) {
        MaxNativeSystemFont.Serif -> UIFontDescriptorSystemDesignSerif
        MaxNativeSystemFont.Monospace -> UIFontDescriptorSystemDesignMonospaced
        else -> null
    }
    return design?.let { font.fontDescriptor.fontDescriptorWithDesign(it) }?.let { UIFont.fontWithDescriptor(it, size) } ?: font
}

internal actual fun measurePlatformNativeText(text: String, style: MaxNativeTextStyle, options: MaxNativeSlotStyle, widthDp: Double): MaxNativeTextSize =
    measureIosNativeText(text, style, options, widthDp, null)

internal fun measureIosNativeText(text: String, style: MaxNativeTextStyle, options: MaxNativeSlotStyle, widthDp: Double, traits: UITraitCollection?): MaxNativeTextSize {
    val label = UILabel().apply { this.text = text; font = nativeUiFont(style, options, traits); numberOfLines = style.maxLines.toLong() }
    return label.sizeThatFits(CGSizeMake(widthDp, Double.MAX_VALUE)).useContents { MaxNativeTextSize(width, height) }
}
