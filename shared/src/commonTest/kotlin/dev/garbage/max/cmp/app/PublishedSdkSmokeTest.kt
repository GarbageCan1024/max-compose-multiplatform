package dev.garbage.max.cmp.app

import dev.garbage.max.cmp.MaxAdError
import dev.garbage.max.cmp.MaxAdErrorKind
import dev.garbage.max.cmp.MaxAds
import dev.garbage.max.cmp.MaxInitializationState
import dev.garbage.max.cmp.MaxAdUnitIds
import kotlin.test.Test
import kotlin.test.assertEquals

class PublishedSdkSmokeTest {
    @Test
    fun hostErrorSummaryOmitsVendorAndAdapterMessages() {
        val error = MaxAdError(MaxAdErrorKind.Load, "private", platformCode = -1, mediatedNetworkMessage = "private")
        assertEquals("Load · code -1", error.summary())
        assertEquals("Load", error.copy(platformCode = null).summary())
    }

    @Test
    fun canResolveTheSdkWithoutStartingAVendorSession() {
        assertEquals(MaxInitializationState.Idle, MaxAds.state.value)
    }

    @Test
    fun singlePlatformConstructorsResolveFromThePublishedApi() {
        assertEquals("", MaxAdUnitIds(android = "android-unit").ios)
        assertEquals("", MaxAdUnitIds(ios = "ios-unit").android)
        assertEquals(MaxAdUnitIds("android", "ios"), MaxAdUnitIds(android = "android", ios = "ios"))
    }

    @Test
    fun verificationHostProvidesOnlyItsOwnPlatformId() {
        val ids = hostAdUnitIds("host-unit")
        assertEquals(listOf("host-unit"), listOf(ids.android, ids.ios).filter { it.isNotBlank() })
    }
}
