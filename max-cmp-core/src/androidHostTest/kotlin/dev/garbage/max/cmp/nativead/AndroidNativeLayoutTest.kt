package dev.garbage.max.cmp.nativead

import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidNativeLayoutTest {
    @Test
    @Config(qualifiers = "400dpi")
    fun realViewCanRemeasureACircularPrivacyClipAtFractionalDpWidth() {
        val app = RuntimeEnvironment.getApplication()
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            box(horizontalAlignment = MaxNativeAlignment.Center) {
                asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(
                    widthDp = 56, paddingDp = 12, clip = MaxNativeClip.Circle,
                ))
            }
        }
        val view = assertNotNull(buildAndroidNativeLayout(app, layout, nativeTestAssets, 320.0))
        val pixels = (1142.0 / 2.5 * app.resources.displayMetrics.density).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(pixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST))
        assertTrue(view.measuredHeight > 0)
    }

    @Test
    fun intrinsicTextUsesTheSameNativeFontAsTheBoundAsset() {
        val app = RuntimeEnvironment.getApplication()
        val face = maxNativeFont(android.graphics.Typeface.MONOSPACE)
        val family = object : MaxNativeFontFamily { override fun face(weight: MaxNativeFontWeight) = face }
        val style = MaxNativeSlotStyle(family = family)
        val textStyle = MaxNativeTextStyle(fontSizeSp = 17.5f, maxLines = 3)
        val copy = "Native text wraps to the width available in the feed"
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title, style, box = MaxNativeBox().width(100.5f).wrapContentHeight(), textStyle = textStyle)
            asset(MaxNativeAsset.PrivacyOptions)
        }
        val assets = nativeTestAssets.copy(text = mapOf(MaxNativeAsset.Title to copy),
            textMeasurer = MaxNativeTextMeasurer { text, font, options, width -> measureAndroidNativeText(app, text, font, options, width) })
        val measured = assertNotNull(layout.measure(320.0, assets))
        val ad = assertNotNull(buildAndroidNativeLayout(app, layout, assets, 320.0))
        val height = measureAndroidNativeText(app, copy, textStyle, style, 100.5).heightDp
        assertEquals(height, measured.nodes.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Title }.bounds.height)
        assertEquals(android.graphics.Typeface.MONOSPACE, assertNotNull(ad.titleTextView).typeface)
        assertTrue(height > textStyle.resolvedSizeSp)
    }

    @Test
    fun fractionalTextCtaPaddingAndNativeCaseTransformation() {
        val app = RuntimeEnvironment.getApplication()
        val ad = assertNotNull(buildAndroidNativeLayout(app, styledNativeTestLayout, nativeTestAssets, 320.0))
        val density = app.resources.displayMetrics.density
        val titleSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14.5f, app.resources.displayMetrics)
        assertEquals(titleSize, assertNotNull(ad.titleTextView).textSize, 0.01f)
        val cta = assertNotNull(ad.callToActionButton)
        cta.text = "LEARN MORE"
        assertEquals("Learn more", cta.transformationMethod.getTransformation(cta.text, cta).toString())
        assertEquals("LEARN MORE", cta.text.toString())
        assertEquals((13.5f * density).roundToInt(), cta.paddingLeft)
    }

    @Test
    fun clippedIconCornerDoesNotReceiveNativeClicks() {
        val app = RuntimeEnvironment.getApplication()
        val ad = assertNotNull(buildAndroidNativeLayout(app, decoratedNativeTestLayout, decoratedNativeTestAssets, 320.0))
        val measured = assertNotNull(decoratedNativeTestLayout.measure(320.0, decoratedNativeTestAssets))
        val density = app.resources.displayMetrics.density
        val width = (320 * density).roundToInt()
        val height = (measured.height * density).roundToInt()
        ad.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        ad.layout(0, 0, width, height)
        val icon = assertNotNull(ad.iconImageView)
        val content = ad.mainView as android.view.ViewGroup
        var clicks = 0
        icon.visibility = View.VISIBLE
        icon.setOnTouchListener { _, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) clicks++
            true
        }
        fun tap(x: Float, y: Float) {
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(0, 0, action, x, y, 0)
                content.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        tap(icon.left + density, icon.top + density)
        assertEquals(0, clicks)
        tap(icon.left + icon.width / 2f, icon.top + icon.height / 2f)
        assertEquals(1, clicks)
    }

    @Test
    fun decoratesTheSdkBoundIconAndKeepsPrivacyVisible() {
        val app = RuntimeEnvironment.getApplication()
        val ad = assertNotNull(buildAndroidNativeLayout(app, decoratedNativeTestLayout, decoratedNativeTestAssets, 320.0))
        val measured = assertNotNull(decoratedNativeTestLayout.measure(320.0, decoratedNativeTestAssets))
        val density = app.resources.displayMetrics.density
        val width = (320 * density).roundToInt()
        val height = (measured.height * density).roundToInt()
        ad.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        ad.layout(0, 0, width, height)
        val content = ad.mainView as android.view.ViewGroup
        val decorated = measured.nodes.indexOfFirst { (it.node as? NativeDecoration)?.box?.border != null }
        val frame = content.getChildAt(decorated).background as GradientDrawable
        assertEquals(20f * density, frame.cornerRadius)
        assertEquals(0.6f, assertNotNull(ad.iconImageView).alpha)
        assertEquals(1f, assertNotNull(ad.optionsContentViewGroup).alpha)
    }

    @Test
    fun maxOwnsBoundNativeChildrenAndMissingAssetsAreOmitted() {
        val app = RuntimeEnvironment.getApplication()
        val ad = assertNotNull(buildAndroidNativeLayout(app, nativeTestLayout, nativeTestAssets, 320.0))
        val title = assertNotNull(ad.titleTextView)
        val options = assertNotNull(ad.optionsContentViewGroup)
        val cta = assertNotNull(ad.callToActionButton)
        assertNull(ad.bodyTextView)
        assertEquals("", title.text.toString())
        assertFalse(cta.hasOnClickListeners())

        val density = app.resources.displayMetrics.density
        for (widthDp in listOf(320, 100, 160)) {
            val width = (widthDp * density).roundToInt()
            val height = (122 * density).roundToInt()
            ad.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            ad.layout(0, 0, width, height)
            assertEquals(widthDp >= 112, options.width > 0)
            assertEquals(widthDp >= 112, title.width > 0)
            assertEquals(widthDp >= 112, cta.height > 0)
        }
        val nativeContent = ad.mainView as android.view.ViewGroup
        val disclosure = (0 until nativeContent.childCount).map(nativeContent::getChildAt)
            .filterIsInstance<TextView>().first { it.text.toString() == "Sponsored" }
        assertTrue(disclosure.width > 0)
    }
}
