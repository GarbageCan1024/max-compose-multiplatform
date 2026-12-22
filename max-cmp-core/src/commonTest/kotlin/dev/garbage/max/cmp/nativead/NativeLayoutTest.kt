package dev.garbage.max.cmp.nativead

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal val nativeTestLayout = maxNativeAdLayout(gapDp = 8) {
    row(gapDp = 8) {
        column(gapDp = 4) {
            attribution("Sponsored")
            asset(MaxNativeAsset.Title, heightDp = 28)
        }
        asset(MaxNativeAsset.PrivacyOptions)
    }
    column {
        asset(MaxNativeAsset.Body)
        asset(MaxNativeAsset.Media)
    }
    asset(MaxNativeAsset.CallToAction)
}

internal val nativeTestAssets = NativeLayoutAssets(
    setOf(MaxNativeAsset.Title, MaxNativeAsset.PrivacyOptions, MaxNativeAsset.CallToAction),
    mediaAspectRatio = null,
)

internal val decoratedNativeTestLayout = maxNativeAdLayout {
    attribution()
    asset(MaxNativeAsset.Title)
    asset(MaxNativeAsset.PrivacyOptions)
    asset(MaxNativeAsset.Icon, heightDp = 40, box = MaxNativeBox(
        widthDp = 40, opacity = 0.6f, clip = MaxNativeClip.Circle,
        border = MaxNativeBorder(2, 0xff29344a.toInt()),
    ))
}

internal val decoratedNativeTestAssets = NativeLayoutAssets(
    setOf(MaxNativeAsset.Title, MaxNativeAsset.PrivacyOptions, MaxNativeAsset.Icon), null,
)

internal val styledNativeTestLayout = maxNativeAdLayout {
    attribution()
    asset(MaxNativeAsset.Title, textStyle = MaxNativeTextStyle(fontSizeSp = 14.5f, fontWeight = MaxNativeFontWeight.Medium))
    asset(MaxNativeAsset.PrivacyOptions)
    callToAction(MaxNativeButtonStyle(horizontalPaddingDp = 13.5f, textCase = MaxNativeButtonTextCase.SentenceCase))
}

class NativeLayoutTest {
    @Test fun fractionalOriginDoesNotInvertTheClipInterval() {
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            box(horizontalAlignment = MaxNativeAlignment.Center) {
                asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(
                    widthDp = 56, paddingDp = 12, clip = MaxNativeClip.Circle,
                ))
            }
        }
        assertNotNull(layout.measure(1142.0 / 2.5, nativeTestAssets))
    }

    @Test fun circleHitTestingWithAFractionalOriginPreservesClippedCorners() {
        assertTrue(MaxNativePreviewClip(200.4, 0.0, 56.0, 56.0, 28.0).containsPoint(228.4, 28.0))
        val circle = MaxNativePreviewClip(200.4, 200.4, 56.0, 56.0, 28.0)
        assertTrue(circle.containsPoint(228.4, 228.4))
        assertTrue(circle.containsPoint(256.4, 228.4))
        assertTrue(!circle.containsPoint(201.0, 201.0))
    }

    @Test fun adjacentFractionalTextDoesNotCoverThePrivacySlot() {
        val layout = maxNativeAdLayout(gapDp = 0) {
            attribution(box = MaxNativeBox().wrapContentHeight())
            asset(MaxNativeAsset.Title, box = MaxNativeBox().wrapContentHeight())
            asset(MaxNativeAsset.PrivacyOptions)
        }
        val preview = layout.preview(320.0, textMeasurer = MaxNativeTextMeasurer { text, _, _, _ ->
            MaxNativeTextSize(80.0, (if (text == "Ad") 35 else 54) / 2.625)
        })
        assertNotNull(preview)
    }

    @Test fun protectedTextMustStayVisibleAfterApplyingArgbAndParentOpacity() {
        val transparent = MaxNativeTextStyle(color = 0x00ffffff)
        fun layout(label: MaxNativeTextStyle = MaxNativeTextStyle(), title: MaxNativeTextStyle = MaxNativeTextStyle(),
            action: MaxNativeTextStyle = MaxNativeTextStyle()) = maxNativeAdLayout {
            column(box = MaxNativeBox(opacity = 0.5f)) {
                attribution(textStyle = label)
                asset(MaxNativeAsset.Title, textStyle = title)
                asset(MaxNativeAsset.PrivacyOptions)
                callToAction(MaxNativeButtonStyle(textStyle = action))
            }
        }
        assertNotNull(layout().measure(320.0, nativeTestAssets))
        assertNull(layout(label = transparent).measure(320.0, nativeTestAssets))
        assertNull(layout(title = transparent).preview(320.0))
        assertNull(layout(action = transparent).preview(320.0))
        assertNull(layout(label = MaxNativeTextStyle(color = 0x04ffffff)).preview(320.0))
    }

    @Test fun buttonInsetsCannotConsumeTheEntireActionLabel() {
        fun layout(padding: Float) = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            callToAction(MaxNativeButtonStyle(horizontalPaddingDp = padding), box = MaxNativeBox(widthDp = 48))
        }
        assertNotNull(layout(8f).measure(320.0, nativeTestAssets))
        assertNull(layout(24f).measure(320.0, nativeTestAssets))
        assertNull(layout(28f).measure(320.0, nativeTestAssets))
    }

    @Test fun protectedAssetsMustStayInsideTheFinalLayoutAndAcceptTouches() {
        fun layout(privacy: MaxNativeBox) = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions, box = privacy)
        }
        val box = MaxNativeBox(widthDp = 32)
        assertNotNull(layout(box).measure(320.0, nativeTestAssets))
        for (invalid in listOf(
            box.copy(offsetXDp = 400f), box.copy(offsetXDp = -20f),
            box.copy(offsetYDp = 14f), box.copy(opacity = 0.005f), box.copy(opacity = 0.01f),
        )) {
            assertNull(layout(invalid).preview(320.0))
            assertNull(layout(invalid).measure(320.0, nativeTestAssets))
        }
        val inherited = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            column(box = MaxNativeBox(opacity = 0.2f)) {
                asset(MaxNativeAsset.PrivacyOptions, box = box.copy(opacity = 0.04f))
            }
        }
        assertNull(inherited.preview(320.0))
        val shiftedGroup = maxNativeAdLayout {
            column(box = MaxNativeBox(offsetYDp = -80f)) {
                attribution()
                asset(MaxNativeAsset.Title)
            }
            asset(MaxNativeAsset.PrivacyOptions)
        }
        assertNull(shiftedGroup.preview(320.0))
    }

    @Test
    fun fillHeightTracksTheTallestRowChildWithoutDoubleCountingMargins() {
        val layout = maxNativeAdLayout {
            attribution()
            row {
                asset(MaxNativeAsset.Title, heightDp = 80)
                asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(widthDp = 32))
                asset(MaxNativeAsset.Icon, box = MaxNativeBox(widthDp = 40).fillMaxHeight()
                    .margin(MaxNativeSpacing(top = 2.5f, bottom = 2.5f)))
            }
        }
        val result = assertNotNull(layout.preview(320.0))
        assertEquals(75.0, result.elements.single { it.text == "Icon" }.heightDp)
    }

    @Test
    fun fractionalGeometryAndMainAxisAlignmentArePreserved() {
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox()) {
            attribution()
            row(gapDp = 2.5f, box = MaxNativeBox().height(60.5f),
                horizontalAlignment = MaxNativeAlignment.End, verticalAlignment = MaxNativeAlignment.End) {
                asset(MaxNativeAsset.Title, heightDp = 20, box = MaxNativeBox().width(80.5f))
                asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(widthDp = 32))
            }
        }
        val preview = assertNotNull(layout.preview(320.0))
        val title = preview.elements.single { it.text == "Title" }
        assertEquals(205.0, title.xDp)
        assertEquals(58.5, title.yDp)
        assertEquals(80.5, title.widthDp)
        assertEquals(78.5, preview.heightDp)
    }

    @Test
    fun intrinsicTextMeasuresAtAvailableWidthAndKeepsPreciseInsets() {
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox()) {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            text("Wrapped", box = MaxNativeBox().wrapContentWidth().wrapContentHeight().padding(2.25f),
                textStyle = MaxNativeTextStyle(fontSizeSp = 17.5f, maxLines = 3))
        }
        val measured = assertNotNull(layout.preview(140.0, textMeasurer = MaxNativeTextMeasurer { _, style, _, width ->
            assertEquals(17.5f, style.resolvedSizeSp)
            MaxNativeTextSize(minOf(200.0, width), if (width < 200) 42.75 else 21.0)
        }))
        val text = measured.elements.single { it.text == "Wrapped" }
        assertEquals(135.5, text.widthDp)
        assertEquals(42.75, text.heightDp)
        assertEquals(2.25, text.xDp)
    }

    @Test
    fun offsetMovesClipAndZIndexDoesNotImplyShadow() {
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            box {
                text("Top", 20, MaxNativeBox(widthDp = 60).zIndex(9f))
                asset(MaxNativeAsset.Media, heightDp = 80)
            }
            asset(MaxNativeAsset.Icon, heightDp = 40,
                box = MaxNativeBox(widthDp = 40).offset(1.25f, 0.5f).clipRounded(7.5f).border(0.75f, 0xff000000.toInt()))
            text("Shadow", 20, MaxNativeBox(widthDp = 70, backgroundColor = 0xffffffff.toInt()).shadow(3.5f).cornerRadius(6.25f))
        }
        val result = assertNotNull(layout.measure(320.0, NativeLayoutAssets(MaxNativeAsset.entries.toSet(), null)))
        assertTrue(result.nodes.indexOfFirst { (it.node as? NativeAttribution)?.text == "Top" } >
            result.nodes.indexOfFirst { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Media })
        val icon = result.nodes.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Icon }
        assertEquals(icon.bounds.x, icon.clips.single().xDp)
        assertEquals(7.5, icon.clips.single().radiusDp)
        val preview = assertNotNull(layout.preview(320.0))
        assertEquals(3.5f, preview.elements.single { it.elevationDp > 0 }.elevationDp)
        assertEquals(6.25, preview.elements.single { it.elevationDp > 0 }.radiusDp)
        assertEquals(0f, preview.elements.single { it.text == "Top" }.elevationDp)
    }

    @Test
    fun fractionalTextAndCtaCasePreserveCreativeCopyUnlessOptedIn() {
        val preview = assertNotNull(styledNativeTestLayout.preview(320.0))
        val title = preview.elements.single { it.text == MaxNativeAsset.Title.name }
        assertEquals(14.5f, title.textStyle?.resolvedSizeSp)
        assertEquals(MaxNativeFontWeight.Medium, title.textStyle?.resolvedWeight)
        val cta = preview.elements.single { it.text == MaxNativeAsset.CallToAction.name }
        assertEquals(13.5f, cta.slotStyle?.button?.horizontalPaddingDp)
        assertEquals("LEARN MORE", MaxNativeButtonTextCase.AsProvided.applyTo("LEARN MORE"))
        assertEquals("Learn more", MaxNativeButtonTextCase.SentenceCase.applyTo("LEARN MORE"))
        assertEquals("Shop at H&M", MaxNativeButtonTextCase.SentenceCase.applyTo("Shop at H&M"))
        assertEquals("123", MaxNativeButtonTextCase.SentenceCase.applyTo("123"))
        assertFailsWith<IllegalArgumentException> { MaxNativeTextStyle(fontSizeSp = Float.NaN) }
    }

    @Test
    fun rowAlignmentMovesNestedClipAndTouchRegionTogether() {
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            row(verticalAlignment = MaxNativeAlignment.End) {
                asset(MaxNativeAsset.Icon, heightDp = 40, box = MaxNativeBox(widthDp = 40, clip = MaxNativeClip.Circle))
                spacer(80)
            }
        }
        val measured = assertNotNull(layout.measure(320.0, decoratedNativeTestAssets))
        val icon = measured.nodes.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Icon }
        val clip = icon.clips.single()
        assertEquals(icon.bounds.y, clip.yDp)
        assertTrue(measured.nodes.clipsTouch(icon.bounds.x + 1, icon.bounds.y + 1))
        assertTrue(!measured.nodes.clipsTouch(icon.bounds.x + 20, icon.bounds.y + 20))
    }

    @Test
    fun previewRetainsClipBorderAndInheritedOpacityWithoutHidingRequiredAssets() {
        val style = MaxNativeBox(widthDp = 40, opacity = 0.5f, clip = MaxNativeClip.Circle,
            backgroundColor = 0xff000000.toInt(), border = MaxNativeBorder(2, 0xffffffff.toInt()))
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            column(box = MaxNativeBox(opacity = 0.5f)) {
                asset(MaxNativeAsset.Icon, heightDp = 40, box = style)
            }
        }
        val elements = assertNotNull(layout.preview(320.0)).elements
        val icon = elements.single { it.text == MaxNativeAsset.Icon.name }
        assertEquals(0.25f, icon.opacity)
        assertEquals(20.0, icon.clips.single().radiusDp)
        assertEquals(style.border, elements.single { it.border != null }.border)
        assertEquals(1f, elements.single { it.text == "Ad" }.opacity)
        val invalid = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(widthDp = 32, clip = MaxNativeClip.Circle))
        }
        assertNull(invalid.preview(320.0))
    }

    @Test
    fun templatesCanMeasureWithLightAndDarkThemes() {
        for (colors in listOf(MaxNativePalette.Light, MaxNativePalette.Dark)) {
            for (layout in listOf(MaxNativeTemplates.compact(colors), MaxNativeTemplates.medium(colors), MaxNativeTemplates.feedCard(colors))) {
                val preview = assertNotNull(layout.preview(320.0))
                assertEquals(colors.surface, preview.elements.first().background)
                assertTrue(preview.elements.any { it.text == "Ad" })
                assertTrue(preview.elements.any { it.text == MaxNativeAsset.PrivacyOptions.name })
            }
        }
    }

    @Test
    fun missingAssetsRemoveEmptyGroupsAndGaps() {
        val layout = assertNotNull(nativeTestLayout.measure(320.0, nativeTestAssets))
        val required = layout.nodes.filter { it.node is NativeAsset || it.node is NativeAttribution }
        assertEquals(4, required.size)
        assertEquals(122.0, layout.height)
        val options = required.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.PrivacyOptions }
        assertEquals(NativeRect(276.0, 12.0, 32.0, 32.0), options.bounds)
        assertEquals(70.0, required.last().bounds.y)
    }

    @Test
    fun mediaUsesWidthAndAspectRatioAndRowsDistributeSpace() {
        val layout = assertNotNull(nativeTestLayout.measure(320.0, NativeLayoutAssets(
            nativeTestAssets.available + MaxNativeAsset.Media, mediaAspectRatio = 2.0,
        )))
        val media = layout.nodes.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Media }
        assertEquals(148.0, media.bounds.height)
        assertEquals(296.0, media.bounds.width)
        assertEquals(278.0, layout.height)
        val small = assertNotNull(nativeTestLayout.measure(160.0, nativeTestAssets))
        val title = small.nodes.single { (it.node as? NativeAsset)?.asset == MaxNativeAsset.Title }
        assertEquals(96.0, title.bounds.width)
        assertTrue(small.nodes.all { it.bounds.x + it.bounds.width <= 160.0 })
    }

    @Test
    fun insufficientWidthSkipsRenderingRatherThanClippingRequiredTargets() {
        assertNull(nativeTestLayout.measure(110.0, nativeTestAssets))
        assertNotNull(nativeTestLayout.measure(112.0, nativeTestAssets))
        val impossibleFixedWidth = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title, box = MaxNativeBox(widthDp = 32))
            asset(MaxNativeAsset.PrivacyOptions)
        }
        assertNull(impossibleFixedWidth.measure(360.0, nativeTestAssets))
    }

    @Test
    fun rejectsAmbiguousBindingsAndMissingDisclosure() {
        assertFailsWith<IllegalArgumentException> {
            maxNativeAdLayout {
                asset(MaxNativeAsset.Title)
                asset(MaxNativeAsset.PrivacyOptions)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            maxNativeAdLayout {
                attribution()
                asset(MaxNativeAsset.Title)
                row { asset(MaxNativeAsset.Title) }
                asset(MaxNativeAsset.PrivacyOptions)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            maxNativeAdLayout {
                attribution()
                asset(MaxNativeAsset.Title)
                asset(MaxNativeAsset.PrivacyOptions, heightDp = 20)
            }
        }
    }
}

class ExpandedNativeLayoutTest {
    @Test
    fun measuresNodeMarginsSizeBoundsAndAspectRatio() {
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox()) {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            asset(MaxNativeAsset.Media, heightDp = 12, box = MaxNativeBox(
                margin = MaxNativeInsets(leftDp = 10, topDp = 5, bottomDp = 7),
                size = MaxNativeSize(minWidthDp = 40, maxWidthDp = 100, minHeightDp = 20, maxHeightDp = 40, aspectRatio = 2.0),
            ))
        }
        val preview = assertNotNull(layout.preview(320.0))
        val media = preview.elements.single { it.text == "Media" }
        assertEquals(10.0, media.xDp)
        assertEquals(100.0, media.widthDp)
        assertEquals(40.0, media.heightDp)
        assertEquals(144.0, preview.heightDp)
    }

    @Test
    fun previewsAsymmetricPaddingCrossAxisAlignmentAndSlotStyle() {
        val style = MaxNativeSlotStyle(alignment = MaxNativeAlignment.End, fontFamily = "serif")
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox(insets = MaxNativeInsets(10, 12, 20, 8))) {
            column(horizontalAlignment = MaxNativeAlignment.End, gapDp = 0) {
                text("Fixed", 18, MaxNativeBox(widthDp = 50), style = style)
                attribution()
            }
            row(verticalAlignment = MaxNativeAlignment.End) {
                asset(MaxNativeAsset.Title, heightDp = 48)
                asset(MaxNativeAsset.PrivacyOptions)
            }
        }
        val preview = assertNotNull(layout.preview(300.0))
        val fixed = preview.elements.single { it.text == "Fixed" }
        assertEquals(230.0, fixed.xDp)
        assertEquals(12.0, fixed.yDp)
        assertEquals(style, fixed.slotStyle)
        val privacy = preview.elements.single { it.text == "PrivacyOptions" }
        assertEquals(64.0, privacy.yDp)
        assertEquals(104.0, preview.heightDp)
    }

    @Test
    fun previewsNestedOverlayAndKeepsMissingSpaceWithoutAView() {
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox()) {
            attribution("Sponsored")
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            spacer(8)
            asset(MaxNativeAsset.Body, MaxNativeSlotStyle(missingAsset = MaxNativeMissingAsset.ReserveSpace), heightDp = 24)
            box(horizontalAlignment = MaxNativeAlignment.End, verticalAlignment = MaxNativeAlignment.End) {
                asset(MaxNativeAsset.Media, heightDp = 50)
                text("Static", 20, box = MaxNativeBox(widthDp = 60))
            }
        }
        val preview = assertNotNull(layout.preview(320.0, mapOf(MaxNativeAsset.Media to "Media")))
        val static = preview.elements.single { it.text == "Static" }
        assertEquals(260.0, static.xDp)
        assertEquals(preview.heightDp - 20, static.yDp)
        assertEquals(174.0, preview.heightDp)
        assertTrue(preview.elements.none { it.text == "Body" })
    }

    @Test
    fun validatesAllInvalidBindingsAndRejectsObscuredPrivacyView() {
        val report = validateMaxNativeAdLayout {
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions, heightDp = 16)
        }
        assertEquals(setOf(MaxNativeLayoutIssueCode.DuplicateAsset, MaxNativeLayoutIssueCode.PrivacyTooSmall,
            MaxNativeLayoutIssueCode.AttributionCount), report.issues.map { it.code }.toSet())
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            box {
                asset(MaxNativeAsset.PrivacyOptions)
                text("Obscuring label", 24)
            }
        }
        assertNull(layout.preview(320.0))
    }
}
