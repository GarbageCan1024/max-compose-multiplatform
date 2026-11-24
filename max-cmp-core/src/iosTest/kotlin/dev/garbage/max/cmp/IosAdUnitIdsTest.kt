package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosAdUnitIdsTest {
    @Test fun actualBridgeSelectsOnlyIosAndRejectsMissingId() {
        val platform = maxPlatform()
        assertEquals("unit", platform.adUnitId(MaxAdUnitIds(ios = "unit")))
        assertEquals("unit", platform.adUnitId(MaxAdUnitIds(ios = "unit", android = " ")))
        val error = assertFailsWith<IllegalArgumentException> { platform.adUnitId(MaxAdUnitIds(android = "other")) }
        assertTrue(error.message.orEmpty().contains("iOS"))
    }

    @Test fun selectiveStartupValidatesBeforeCallingTheNativeSdk() {
        var ready = false
        val error = assertFailsWith<IllegalArgumentException> {
            maxPlatform().start(MaxConfiguration("test-key"), MaxStartupOptions(adUnits = listOf(MaxAdUnitIds(android = "other")))) { ready = true }
        }
        assertFalse(ready)
        assertTrue(error.message.orEmpty().contains("ios ="))
    }

    @Test fun nativeLoaderRejectsMissingIdBeforeAllocatingOrCallingBack() {
        var callbacks = 0
        val error = assertFailsWith<IllegalArgumentException> {
            requestNativeAd(MaxPlacement("native", MaxAdUnitIds(android = "other")), { callbacks++ }, { callbacks++ })
        }
        assertEquals(0, callbacks)
        assertTrue(error.message.orEmpty().contains("iOS"))
    }
}
