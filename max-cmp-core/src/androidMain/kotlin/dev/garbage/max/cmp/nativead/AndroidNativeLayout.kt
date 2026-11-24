package dev.garbage.max.cmp.nativead

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import java.util.WeakHashMap
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.MotionEvent
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.applovin.mediation.nativeAds.MaxNativeAdView
import com.applovin.mediation.nativeAds.MaxNativeAdViewBinder
import kotlin.math.roundToInt

internal fun buildAndroidNativeLayout(
    context: Context,
    layout: MaxNativeAdLayout,
    assets: NativeLayoutAssets,
    widthDp: Double,
): MaxNativeAdView? {
    val measured = layout.measure(widthDp, assets) ?: return null
    val content = AndroidNativeLayoutContent(context, layout, assets, widthDp, measured)
    val binder = MaxNativeAdViewBinder.Builder(content)
    measured.nodes.forEachIndexed { index, placed ->
        val id = content.getChildAt(index).id
        when ((placed.node as? NativeAsset)?.asset) {
            MaxNativeAsset.Title -> binder.setTitleTextViewId(id)
            MaxNativeAsset.Advertiser -> binder.setAdvertiserTextViewId(id)
            MaxNativeAsset.Body -> binder.setBodyTextViewId(id)
            MaxNativeAsset.CallToAction -> binder.setCallToActionButtonId(id)
            MaxNativeAsset.Icon -> binder.setIconImageViewId(id)
            MaxNativeAsset.Media -> binder.setMediaContentViewGroupId(id)
            MaxNativeAsset.StarRating -> binder.setStarRatingContentViewGroupId(id)
            MaxNativeAsset.PrivacyOptions -> binder.setOptionsContentViewGroupId(id)
            null -> Unit
        }
    }
    return MaxNativeAdView(binder.build(), context)
}

private class AndroidNativeLayoutContent(
    context: Context,
    private val layout: MaxNativeAdLayout,
    private val assets: NativeLayoutAssets,
    private val widthHint: Double,
    measured: NativeLayoutMeasure,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private var positions = measured.nodes
    private var clipPaths = emptyMap<View, List<Path>>()

    init {
        for ((node) in positions) {
            addView(createView(node).apply { id = View.generateViewId() })
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(pixels(widthHint), widthMeasureSpec).let {
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST) MeasureSpec.getSize(widthMeasureSpec) else it
        }
        val measured = layout.measure(width.toDouble() / density, assets)
        val contentHeight = measured?.let { pixels(it.height) } ?: 0
        val height = resolveSize(contentHeight, heightMeasureSpec)
        positions = measured?.nodes.orEmpty().takeIf { contentHeight <= height }.orEmpty()
        for (index in 0 until childCount) {
            val bounds = positions.getOrNull(index)?.bounds
            val widthPx = bounds?.let { pixels(it.x + it.width) - pixels(it.x) } ?: 0
            val heightPx = bounds?.let { pixels(it.y + it.height) - pixels(it.y) } ?: 0
            getChildAt(index).measure(
                MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(heightPx, MeasureSpec.EXACTLY),
            )
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val paths = mutableMapOf<View, List<Path>>()
        for (index in 0 until childCount) {
            val placed = positions.getOrNull(index)
            val bounds = placed?.bounds
            val child = getChildAt(index)
            if (bounds == null) {
                child.layout(0, 0, 0, 0)
            } else {
                child.layout(pixels(bounds.x), pixels(bounds.y), pixels(bounds.x + bounds.width), pixels(bounds.y + bounds.height))
                child.alpha = placed.opacity
                if (placed.clips.isNotEmpty()) paths[child] = placed.clips.map { clip ->
                    val rect = RectF(pixels(clip.xDp).toFloat(), pixels(clip.yDp).toFloat(),
                        pixels(clip.xDp + clip.widthDp).toFloat(), pixels(clip.yDp + clip.heightDp).toFloat())
                    Path().apply { addRoundRect(rect, (clip.radiusDp * density).toFloat(), (clip.radiusDp * density).toFloat(), Path.Direction.CW) }
                }
            }
        }
        clipPaths = paths
    }

    private val shadows = mutableMapOf<View, android.graphics.Bitmap>()

    private fun drawShadow(canvas: Canvas, child: View) {
        val node = positions.getOrNull(indexOfChild(child))?.node as? NativeDecoration ?: return
        val elevation = node.box.elevationDp * density
        if (elevation <= 0 || child.width <= 0 || child.height <= 0) return
        val inset = kotlin.math.ceil(elevation * 3).toInt()
        val width = child.width + inset * 2
        val height = child.height + inset * 2
        val bitmap = shadows[child]?.takeIf { it.width == width && it.height == height } ?: run {
            shadows.remove(child)?.recycle()
            android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888).also { image ->
                val offscreen = Canvas(image)
                val rect = RectF(inset.toFloat(), inset.toFloat(), (inset + child.width).toFloat(), (inset + child.height).toFloat())
                val radius = (node.radiusDp * density).toFloat()
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    setShadowLayer(elevation, 0f, elevation / 2, 0x38000000)
                }
                offscreen.drawRoundRect(rect, radius, radius, paint)
                paint.clearShadowLayer()
                paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
                offscreen.drawRoundRect(rect, radius, radius, paint)
                shadows[child] = image
            }
        }
        canvas.drawBitmap(bitmap, (child.left - inset).toFloat(), (child.top - inset).toFloat(), null)
    }

    override fun onDetachedFromWindow() {
        shadows.values.forEach { it.recycle() }
        shadows.clear()
        super.onDetachedFromWindow()
    }

    private var clippedGesture = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            clippedGesture = positions.clipsTouch(event.x / density.toDouble(), event.y / density.toDouble())
        }
        if (!clippedGesture) return super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) clippedGesture = false
        return true
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val paths = clipPaths[child].orEmpty()
        val saved = canvas.save()
        return try {
            paths.forEach { canvas.clipPath(it) }
            drawShadow(canvas, child)
            super.drawChild(canvas, child, drawingTime)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun createView(node: NativeNode): View = when (node) {
        is NativeAsset -> when (node.asset) {
            MaxNativeAsset.Title, MaxNativeAsset.Advertiser, MaxNativeAsset.Body ->
                TextView(context).apply { styleText(node.textStyle, node.style) }
            MaxNativeAsset.CallToAction -> Button(context).apply {
                minimumWidth = 0
                minimumHeight = 0
                setAllCaps(false)
                node.style.button?.let { button ->
                    val inset = (button.horizontalPaddingDp * density).roundToInt()
                    setPadding(inset, paddingTop, inset, paddingBottom)
                    if (button.textCase != MaxNativeButtonTextCase.AsProvided) {
                        transformationMethod = object : android.text.method.TransformationMethod {
                            override fun getTransformation(source: CharSequence?, view: View?): CharSequence? =
                                source?.toString()?.let(button.textCase::applyTo)
                            override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) = Unit
                        }
                    }
                }
                if (node.box.backgroundColor != null || node.box.border != null) background = null
                styleText(node.textStyle, node.style)
            }
            MaxNativeAsset.Icon -> ImageView(context).apply {
                scaleType = when (node.style.imageScale) {
                    MaxNativeImageScale.Fit -> ImageView.ScaleType.FIT_CENTER
                    MaxNativeImageScale.Crop -> ImageView.ScaleType.CENTER_CROP
                    MaxNativeImageScale.Fill -> ImageView.ScaleType.FIT_XY
                }
            }
            MaxNativeAsset.Media, MaxNativeAsset.StarRating, MaxNativeAsset.PrivacyOptions -> FrameLayout(context)
        }
        is NativeAttribution -> TextView(context).apply {
            text = node.text
            styleText(node.textStyle, node.style)
        }
        is NativeDecoration -> View(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = GradientDrawable().apply {
                setColor(node.box.backgroundColor ?: 0)
                cornerRadius = (node.radiusDp * density).toFloat()
                node.box.border?.let { setStroke(pixels(it.resolvedWidthDp.toDouble()).coerceAtLeast(1), it.color) }
            }
        }
        is NativeGroup, is NativeSpacer -> error("Groups should be resolved before view creation.")
    }

    private fun TextView.styleText(style: MaxNativeTextStyle, options: MaxNativeSlotStyle) {
        setTextColor(style.color)
        textSize = style.resolvedSizeSp
        typeface = nativeTypeface(context, style, options)
        gravity = Gravity.CENTER_VERTICAL or when (options.alignment) {
            MaxNativeAlignment.Start -> Gravity.START
            MaxNativeAlignment.Center -> Gravity.CENTER_HORIZONTAL
            MaxNativeAlignment.End -> Gravity.END
        }
        maxLines = style.maxLines
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun pixels(dp: Double): Int = (dp * density).roundToInt()
}

private val nativeTypefaces = WeakHashMap<MaxNativeFont, Typeface>()

internal fun MaxNativeFont.typeface(context: Context): Typeface? {
    (platformFace as? Typeface)?.let { return it }
    nativeTypefaces[this]?.let { return it }
    return runCatching {
        val file = File.createTempFile("max-native-font-", ".ttf", context.cacheDir)
        try {
            file.writeBytes(data)
            Typeface.createFromFile(file).also { nativeTypefaces[this] = it }
        } finally {
            file.delete()
        }
    }.getOrNull()
}

/** Captures a Compose-resolved Android font without exposing it in common APIs. */
public fun maxNativeFont(typeface: Typeface): MaxNativeFont = MaxNativeFont(typeface)

internal fun nativeTypeface(context: Context, style: MaxNativeTextStyle, options: MaxNativeSlotStyle): Typeface {
    options.family?.face(style.resolvedWeight)?.typeface(context)?.let { return it }
    val system = when (options.family?.system) {
        MaxNativeSystemFont.Serif -> Typeface.SERIF
        MaxNativeSystemFont.Monospace -> Typeface.MONOSPACE
        else -> Typeface.SANS_SERIF
    }
    val base = options.font?.typeface(context) ?: options.fontFamily?.let { Typeface.create(it, Typeface.NORMAL) } ?: system
    return when (style.resolvedWeight) {
        MaxNativeFontWeight.Normal -> Typeface.create(base, Typeface.NORMAL)
        MaxNativeFontWeight.Bold -> Typeface.create(base, Typeface.BOLD)
        MaxNativeFontWeight.Medium -> if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(base, 500, false)
            else Typeface.create(if (base === Typeface.SANS_SERIF) Typeface.create("sans-serif-medium", Typeface.NORMAL) else base, Typeface.NORMAL)
    }
}

internal actual fun measurePlatformNativeText(text: String, style: MaxNativeTextStyle, options: MaxNativeSlotStyle, widthDp: Double): MaxNativeTextSize {
    val context = dev.garbage.max.cmp.maxBannerContext()
    return measureAndroidNativeText(context, text, style, options, widthDp)
}

internal fun measureAndroidNativeText(context: Context, text: String, style: MaxNativeTextStyle, options: MaxNativeSlotStyle, widthDp: Double): MaxNativeTextSize {
    val density = context.resources.displayMetrics.density
    val view = TextView(context).apply {
        this.text = text
        textSize = style.resolvedSizeSp
        typeface = nativeTypeface(context, style, options)
        maxLines = style.maxLines
    }
    view.measure(View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt().coerceAtLeast(1), View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    return MaxNativeTextSize(view.measuredWidth / density.toDouble(), view.measuredHeight / density.toDouble())
}
