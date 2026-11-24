package dev.garbage.max.cmp

import com.applovin.mediation.MaxAd
import com.applovin.sdk.AppLovinSdkUtils
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AndroidAdReviewIdsTest {
    @Test fun lateIdsBelongToNativeIdentityEvenWhenUnitsAndEqualityMatch() {
        val ids = AndroidAdReviewIds()
        val previous = fakeAd()
        val current = fakeAd()
        ids.onCreativeIdGenerated("previous-id", previous)
        assertNull(ids[current])
        ids.onCreativeIdGenerated("current-id", current)
        assertEquals("previous-id", ids[previous])
        assertEquals("current-id", ids[current])
    }

    @Test fun blankCallbacksDoNotEraseAnAvailableId() {
        val ids = AndroidAdReviewIds()
        val ad = fakeAd()
        ids.onCreativeIdGenerated(" ", ad)
        assertNull(ids[ad])
        ids.onCreativeIdGenerated("review-id", ad)
        ids.onCreativeIdGenerated("", ad)
        assertEquals("review-id", ids[ad])
    }

    @Test fun nextEventIncludesAnAsynchronousIdWithoutCallingTheDeprecatedGetter() {
        val ad = fakeAd()
        val events = mutableListOf<MaxAdEvent>()
        val listener = AndroidFullScreenListener("placement") { events += it }
        listener.onAdLoaded(ad)
        val loaded = (events.single() as MaxAdEvent.Loaded).ad
        assertNull(loaded.adReviewCreativeId)

        androidAdReviewIds.onCreativeIdGenerated("review-id", ad)
        assertEquals(1, events.size)
        listener.onAdClicked(ad)
        assertEquals("review-id", (events.last() as MaxAdEvent.Clicked).ad.adReviewCreativeId)
        assertNull(loaded.adReviewCreativeId)
    }

    private fun fakeAd(): MaxAd = Proxy.newProxyInstance(
        MaxAd::class.java.classLoader, arrayOf(MaxAd::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getAdUnitId" -> "same-unit"
            "getCreativeId" -> "same-creative"
            "getSize" -> AppLovinSdkUtils.Size(320, 50)
            "getRequestLatencyMillis" -> 0L
            "getAdReviewCreativeId" -> error("The deprecated Ad Review getter must not be called.")
            "equals" -> true
            "hashCode" -> 1
            "toString" -> "FakeMaxAd"
            else -> null
        }
    } as MaxAd
}
