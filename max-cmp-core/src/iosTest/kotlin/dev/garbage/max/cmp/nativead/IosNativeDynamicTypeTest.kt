@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package dev.garbage.max.cmp.nativead

import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import platform.UIKit.*
import kotlin.test.*

class IosNativeDynamicTypeTest {
    @Test fun changingContentSizeRemeasuresWithoutReplacingTheBoundViewOrRemovingHostPins() {
        val text = "A long native headline that needs more lines when the reader increases the text size"
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(widthDp = 32))
            asset(MaxNativeAsset.Title, box = MaxNativeBox().wrapContentHeight(),
                textStyle = MaxNativeTextStyle(fontSizeSp = 17.5f, maxLines = 6))
        }
        val assets = nativeTestAssets.copy(text = mapOf(MaxNativeAsset.Title to text),
            textMeasurer = MaxNativeTextMeasurer(::measurePlatformNativeText))
        var measured = 0.0
        val ad = assertNotNull(buildIosNativeLayout(layout, assets, 320.0, null) { _, height -> measured = height })
        val title = assertNotNull(ad.titleLabel)
        title.text = text
        val window = UIWindow(frame = CGRectMake(0.0, 0.0, 320.0, 2000.0))
        val host = UIView(frame = CGRectMake(0.0, 0.0, 320.0, 1000.0))
        window.traitOverrides.preferredContentSizeCategory = UIContentSizeCategoryLarge
        window.hidden = false
        window.addSubview(host)
        host.addSubview(ad)
        ad.translatesAutoresizingMaskIntoConstraints = false
        val pins = listOf(ad.leftAnchor.constraintEqualToAnchor(host.leftAnchor), ad.rightAnchor.constraintEqualToAnchor(host.rightAnchor),
            ad.topAnchor.constraintEqualToAnchor(host.topAnchor), ad.bottomAnchor.constraintEqualToAnchor(host.bottomAnchor))
        NSLayoutConstraint.activateConstraints(pins)
        fun settle() { window.layoutIfNeeded(); NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.2)) }
        try {
            settle()
            val initial = measured
            val initialFont = title.font.pointSize
            assertTrue(initial > 0)
            host.setFrame(CGRectMake(0.0, 0.0, 320.0, initial))
            settle()
            window.traitOverrides.preferredContentSizeCategory = UIContentSizeCategoryAccessibilityExtraExtraExtraLarge
            settle()
            val grown = measured
            assertTrue(grown > initial * 1.3, "$initial -> $grown")
            assertTrue(title.font.pointSize > initialFont * 1.5)
            host.setFrame(CGRectMake(0.0, 0.0, 320.0, grown))
            settle()
            assertEquals(grown, measured, 0.5)
            assertTrue(pins.all { it.active })
            assertTrue(ad.superview == host)
            assertTrue(ad.titleLabel == title)
            assertEquals(320.0, ad.frame.useContents { size.width }, 0.5)
            assertTrue(title.frame.useContents { size.height } > 0)
            window.traitOverrides.preferredContentSizeCategory = UIContentSizeCategoryLarge
            settle()
            assertEquals(initial, measured, 0.5)
        } finally { window.hidden = true; ad.removeFromSuperview(); host.removeFromSuperview() }
    }
}
