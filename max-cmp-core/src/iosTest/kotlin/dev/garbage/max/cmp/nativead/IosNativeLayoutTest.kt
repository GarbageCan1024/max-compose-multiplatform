@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.garbage.max.cmp.nativead

import dev.garbage.max.cmp.IosNativeAssets
import dev.garbage.max.cmp.MaxNativeLayout
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.UIKit.contentEdgeInsets
import platform.UIKit.UILabel
import platform.UIKit.UIView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosNativeLayoutTest {
    @Test fun standardPlatformLayoutsReservePrivacyAndSeparateTitleAndAdvertiser() {
        for (layout in MaxNativeLayout.entries) {
            val assets = IosNativeAssets(layout)
            assets.setFrame(CGRectMake(0.0, 0.0, 320.0, 300.0))
            assets.setNeedsLayout()
            assets.layoutIfNeeded()
            assets.options.frame.useContents {
                assertTrue(size.width >= 32.0 && size.height >= 32.0)
                assertTrue(origin.x + size.width <= 320.0)
            }
            val titleBottom = assets.title.frame.useContents { origin.y + size.height }
            assertTrue(assets.advertiser.frame.useContents { origin.y } >= titleBottom)
        }
    }

    @Test
    fun intrinsicTextUsesTheResolvedUIKitFaceAndSystemFamilies() {
        val face = maxNativeFont(platform.UIKit.UIFont.monospacedSystemFontOfSize(12.0, platform.UIKit.UIFontWeightMedium))
        val family = object : MaxNativeFontFamily { override fun face(weight: MaxNativeFontWeight) = face }
        val options = MaxNativeSlotStyle(family = family)
        val style = MaxNativeTextStyle(fontSizeSp = 17.5f, maxLines = 3)
        val copy = "Native text wraps to the width available in the feed"
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title, options, box = MaxNativeBox().width(100.5f).wrapContentHeight(), textStyle = style)
            asset(MaxNativeAsset.PrivacyOptions)
        }
        val assets = nativeTestAssets.copy(text = mapOf(MaxNativeAsset.Title to copy), textMeasurer = MaxNativeTextMeasurer(::measurePlatformNativeText))
        val measured = assertNotNull(layout.measure(320.0, assets))
        val ad = assertNotNull(buildIosNativeLayout(layout, assets, 320.0, null))
        assertEquals(nativeUiFont(style, options).fontName, assertNotNull(ad.titleLabel).font.fontName)
        assertEquals(measurePlatformNativeText(copy, style, options, 100.5).heightDp,
            measured.nodes.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Title }.bounds.height)
        assertTrue(nativeUiFont(style, MaxNativeSlotStyle(family = MaxNativeSystemFont.Serif)).fontName !=
            nativeUiFont(style, MaxNativeSlotStyle(family = MaxNativeSystemFont.Monospace)).fontName)
        kotlin.test.assertNull(maxNativeFont(byteArrayOf(0, 1, 2)))
    }

    @Test
    fun fractionalTextAndCtaStylesReachBoundUIKitViews() {
        val ad = assertNotNull(buildIosNativeLayout(styledNativeTestLayout, nativeTestAssets, 320.0, null))
        assertEquals(platform.UIKit.UIFontMetrics.defaultMetrics.scaledFontForFont(
            platform.UIKit.UIFont.systemFontOfSize(14.5, platform.UIKit.UIFontWeightMedium)).pointSize,
            assertNotNull(ad.titleLabel).font.pointSize)
        val cta = assertNotNull(ad.callToActionButton)
        cta.setTitle("LEARN MORE", platform.UIKit.UIControlStateNormal)
        assertEquals("Learn more", cta.titleForState(platform.UIKit.UIControlStateNormal))
        assertEquals(13.5, cta.contentEdgeInsets.useContents { left })
        cta.setTitle("Shop at H&M", platform.UIKit.UIControlStateNormal)
        assertEquals("Shop at H&M", cta.titleForState(platform.UIKit.UIControlStateNormal))
    }

    @Test
    fun clippedIconCornerIsExcludedFromTheNativeTouchTarget() {
        val ad = assertNotNull(buildIosNativeLayout(decoratedNativeTestLayout, decoratedNativeTestAssets, 320.0, null))
        val measured = assertNotNull(decoratedNativeTestLayout.measure(320.0, decoratedNativeTestAssets))
        ad.setFrame(CGRectMake(0.0, 0.0, 320.0, measured.height))
        ad.layoutIfNeeded()
        val content = ad.subviews.filterIsInstance<UIView>().single()
        content.layoutIfNeeded()
        val icon = assertNotNull(ad.iconImageView)
        icon.userInteractionEnabled = true
        val (x, y) = icon.frame.useContents { origin.x to origin.y }
        val corner = content.hitTest(platform.CoreGraphics.CGPointMake(x + 1, y + 1), null)
        val center = content.hitTest(platform.CoreGraphics.CGPointMake(x + 20, y + 20), null)
        assertTrue(content.isEqual(corner))
        assertTrue(icon.isEqual(center))
    }

    @Test
    fun masksTheSdkBoundIconAndKeepsPrivacyVisible() {
        val ad = assertNotNull(buildIosNativeLayout(decoratedNativeTestLayout, decoratedNativeTestAssets, 320.0, null))
        val measured = assertNotNull(decoratedNativeTestLayout.measure(320.0, decoratedNativeTestAssets))
        ad.setFrame(CGRectMake(0.0, 0.0, 320.0, measured.height))
        ad.layoutIfNeeded()
        val content = ad.subviews.filterIsInstance<UIView>().single()
        content.layoutIfNeeded()
        val icon = assertNotNull(ad.iconImageView)
        assertEquals(0.6, icon.alpha, 0.001)
        assertNotNull(icon.layer.mask)
        assertEquals(1.0, assertNotNull(ad.optionsContentView).alpha)
        val decoration = measured.nodes.indexOfFirst { (it.node as? NativeDecoration)?.box?.border != null }
        assertEquals(2.0, content.subviews.filterIsInstance<UIView>()[decoration].layer.borderWidth)
    }

    @Test
    fun maxBindsTaggedNativeChildrenAndKeepsAdapterContainer() {
        val adapter = UIView().apply { tag = 8401 }
        val ad = assertNotNull(buildIosNativeLayout(nativeTestLayout, nativeTestAssets, 320.0, adapter))
        val title = assertNotNull(ad.titleLabel)
        val cta = assertNotNull(ad.callToActionButton)
        val options = assertNotNull(ad.optionsContentView)
        assertTrue(adapter.isEqual(ad.viewWithTag(8401)))
        assertTrue(title.isDescendantOfView(adapter))
        assertTrue(cta.isDescendantOfView(adapter))
        val content = adapter.subviews.filterIsInstance<UIView>().single()
        assertEquals(listOf("Sponsored"), content.subviews.filterIsInstance<UILabel>().mapNotNull { it.text })

        for (width in listOf(320.0, 100.0, 160.0)) {
            ad.setFrame(CGRectMake(0.0, 0.0, width, 122.0))
            ad.layoutIfNeeded()
            content.layoutIfNeeded()
            assertEquals(if (width >= 112.0) 32.0 else 0.0, options.frame.useContents { size.width })
            assertEquals(width >= 112.0, title.frame.useContents { size.width > 0.0 })
        }
    }
}
