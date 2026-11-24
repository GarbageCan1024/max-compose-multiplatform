package dev.garbage.max.cmp.compose

import dev.garbage.max.cmp.MaxNativeFeedWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MaxNativeFeedWindowTest {
    private val slots = mapOf(10 to "previous", 50 to "current", 90 to "next", 130 to "later")

    @Test fun defaultWindowFindsNeighboringAdsAcrossContentAndReversesDirection() {
        assertEquals(
            MaxNativeFeedWindow(listOf("current"), listOf("next"), listOf("previous")),
            nativeFeedWindowForViewport(listOf(49, 50, 51), 150, slots, forward = true),
        )
        assertEquals(
            MaxNativeFeedWindow(listOf("current"), listOf("previous"), listOf("next")),
            nativeFeedWindowForViewport(listOf(49, 50, 51), 150, slots, forward = false),
        )
        assertEquals(
            MaxNativeFeedWindow(listOf("current"), listOf("next", "later")),
            nativeFeedWindowForViewport(listOf(50), 150, slots, forward = true, prefetchItems = 2, retainItems = 0),
        )
    }

    @Test fun transientMeasurementPreservesDemandWhileDatasetRemovalClearsIt() {
        assertNull(nativeFeedWindowForViewport(emptyList(), 150, slots, forward = true))
        assertEquals(MaxNativeFeedWindow(emptyList()), nativeFeedWindowForViewport(listOf(50), 0, slots, forward = true))
        assertEquals(
            MaxNativeFeedWindow(emptyList(), retained = listOf("previous")),
            nativeFeedWindowForViewport(listOf(50), 40, slots, forward = true),
        )
    }

    @Test fun duplicateKeysAcrossBandsOccupyOnlyOneSlot() {
        assertEquals(
            MaxNativeFeedWindow(listOf("current"), listOf("next")),
            nativeFeedWindowForViewport(listOf(50), 150, slots + (10 to "current"), forward = true),
        )
    }
}
