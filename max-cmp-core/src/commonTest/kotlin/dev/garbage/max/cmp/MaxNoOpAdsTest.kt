package dev.garbage.max.cmp

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class MaxNoOpAdsTest {
    @Test
    fun supportsHostControllerCallsWithoutAccessingThePlatform() = runTest {
        val manager: MaxAdManager = MaxNoOpAds
        val placement = MaxPlacement("disabled", MaxAdUnitIds("android", "ios"))
        assertIs<MaxInitializationState.Idle>(manager.initialize(MaxConfiguration("unused")))
        assertFalse(manager.canRequestAds.value)
        assertIs<MaxLoadState.Failed>(manager.openBanner(placement).refresh())
        assertIs<MaxShowResult.Unavailable>(manager.openFullScreen(MaxFormat.Interstitial, placement).show())
        assertNull(manager.openNativeFeed(placement))
    }
}
