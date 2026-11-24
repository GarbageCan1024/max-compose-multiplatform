package dev.garbage.max.cmp

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidAdUnitIdsTest {
    @Test fun actualBridgeSelectsOnlyAndroidAndRejectsMissingId() {
        val platform = maxPlatform()
        assertEquals("unit", platform.adUnitId(MaxAdUnitIds(android = "unit")))
        assertEquals("unit", platform.adUnitId(MaxAdUnitIds(android = "unit", ios = " ")))
        val error = assertFailsWith<IllegalArgumentException> { platform.adUnitId(MaxAdUnitIds(ios = "other")) }
        assertTrue(error.message.orEmpty().contains("Android"))
    }

    @Test fun selectiveStartupValidatesBeforeCallingTheNativeSdk() {
        var ready = false
        val error = assertFailsWith<IllegalArgumentException> {
            maxPlatform().start(MaxConfiguration("test-key"), MaxStartupOptions(adUnits = listOf(MaxAdUnitIds(ios = "other")))) { ready = true }
        }
        assertFalse(ready)
        assertTrue(error.message.orEmpty().contains("android ="))
    }

    @Test fun nativeLoaderRejectsMissingIdBeforeAllocatingOrCallingBack() {
        var callbacks = 0
        val error = assertFailsWith<IllegalArgumentException> {
            requestNativeAd(MaxPlacement("native", MaxAdUnitIds(ios = "other")), { callbacks++ }, { callbacks++ })
        }
        assertEquals(0, callbacks)
        assertTrue(error.message.orEmpty().contains("Android"))
    }
}
