package dev.garbage.max.cmp.nativead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class NativeLayoutSizingTest {
    @Test fun columnWeightsDivideBoundedHeightAfterFixedSiblings() {
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox(paddingDp = 0)) {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            column(box = MaxNativeBox().height(240f)) {
                text("fixed", 40)
                text("one", box = MaxNativeBox().height(90f).weight(1f))
                text("three", box = MaxNativeBox().weight(3f))
            }
        }
        val preview = assertNotNull(layout.preview(320.0))
        assertEquals(40.0, preview.elements.single { it.text == "fixed" }.heightDp)
        assertEquals(50.0, preview.elements.single { it.text == "one" }.heightDp)
        assertEquals(150.0, preview.elements.single { it.text == "three" }.heightDp)
    }

    @Test fun weightsRedistributeConstrainedSpaceAndExcludeMargins() {
        val layout = maxNativeAdLayout(gapDp = 0, box = MaxNativeBox(paddingDp = 0)) {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            row {
                text("bounded", 24, box = MaxNativeBox(dimensions = MaxNativeDimensions(maxWidthDp = 60f)).weight(1f))
                text("left", 24, box = MaxNativeBox().weight(1f).margin(MaxNativeSpacing(left = 10f, right = 10f)))
                text("right", 24, box = MaxNativeBox().weight(1f))
            }
        }
        val preview = assertNotNull(layout.preview(320.0))
        assertEquals(60.0, preview.elements.single { it.text == "bounded" }.widthDp)
        assertEquals(120.0, preview.elements.single { it.text == "left" }.widthDp)
        assertEquals(120.0, preview.elements.single { it.text == "right" }.widthDp)
    }

    @Test fun anImpossibleWeightedPrivacyHeightRejectsTheLayoutWithoutThrowing() {
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            column(box = MaxNativeBox().height(80f)) {
                asset(MaxNativeAsset.PrivacyOptions, box = MaxNativeBox(dimensions = MaxNativeDimensions(maxHeightDp = 16f)).weight(1f))
            }
        }
        kotlin.test.assertNull(layout.preview(320.0))
    }

    @Test fun equalRowWeightsShouldAllocateEqualWidths() {
        val layout = maxNativeAdLayout {
            attribution()
            row {
                asset(MaxNativeAsset.Title, heightDp = 30, box = MaxNativeBox().weight(1f))
                text("Other", 30, box = MaxNativeBox().weight(1f))
            }
            asset(MaxNativeAsset.PrivacyOptions)
        }
        val preview = assertNotNull(layout.preview(320.0))
        val title = preview.elements.single { it.text == "Title" }
        val other = preview.elements.single { it.text == "Other" }
        assertEquals(title.widthDp, other.widthDp, "Equal weights should divide the available row width equally")
    }
    @Test fun wrappingContainerShouldKeepChildIntrinsicWidth() {
        val layout = maxNativeAdLayout {
            attribution()
            asset(MaxNativeAsset.Title)
            asset(MaxNativeAsset.PrivacyOptions)
            column(box = MaxNativeBox().wrapContentWidth()) {
                text("WIDE", box = MaxNativeBox().wrapContentWidth().wrapContentHeight())
            }
        }
        val preview = assertNotNull(layout.preview(320.0, textMeasurer = MaxNativeTextMeasurer { _, _, _, _ -> MaxNativeTextSize(120.0, 20.0) }))
        assertEquals(120.0, preview.elements.single { it.text == "WIDE" }.widthDp)
    }
}
