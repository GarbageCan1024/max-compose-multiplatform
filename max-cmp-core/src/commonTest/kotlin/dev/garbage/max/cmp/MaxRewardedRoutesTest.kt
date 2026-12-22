package dev.garbage.max.cmp

import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

class MaxRewardedRoutesTest {
    private val placement = MaxPlacement("reward", MaxAdUnitIds(android = "unit"))
    private val info = MaxAdInfo("unit", null, null, null, null, null)

    @Test fun expiryBetweenHandoffAndFirstDisplayKeepsThePresentationOwner() {
        val routes = MaxRewardedRoutes<Any> {}
        val events = mutableListOf<MaxAdEvent>()
        val owner = routes.open(placement, events::add, {}, { fail("Replaced a creative handed to MAX") })
        val original = Any()
        val replacement = Any()
        assertFalse(owner.beginPresentation())
        owner.begin()
        routes.loaded(original, info)
        assertTrue(owner.beginPresentation())
        assertFalse(owner.beginPresentation())
        routes.expired(original, replacement, info)
        routes.event(replacement) { MaxAdEvent.RewardEarned(it, MaxReward(3, "wrong")) }
        routes.event(original) { MaxAdEvent.Displayed(it, info) }
        routes.event(original) { MaxAdEvent.RewardEarned(it, MaxReward(1, "coin")) }
        routes.event(original) { MaxAdEvent.Dismissed(it, info) }
        routes.event(original) { MaxAdEvent.Paid(it, info, MaxAdValue(1, MaxRevenuePrecision.Exact)) }
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Displayed>().size)
        assertEquals(1L, events.filterIsInstance<MaxAdEvent.RewardEarned>().single().reward.amount)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Dismissed>().size)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Paid>().size)
        owner.close()
    }

    @Test fun rejectedOrFailedShowDoesNotPreventTheNextOwnerFromLoading() {
        for (callback in listOf(false, true)) {
            val routes = MaxRewardedRoutes<Any>(keepNativeStateOnEmpty = true) {}
            val original = Any()
            val first = routes.open(placement, {}, {}, {})
            first.begin()
            routes.loaded(original, info)
            assertTrue(first.beginPresentation())
            if (callback) routes.event(original) {
                MaxAdEvent.DisplayFailed(it, MaxAdError(MaxAdErrorKind.Display, "Failed to display"))
            }
            // The controller closes the driver for both synchronous and callback failures.
            first.close()
            val next = routes.open(placement, {}, {}, {})
            next.begin()
            routes.loaded(Any(), info)
            assertTrue(next.beginPresentation())
            next.close()
        }
    }

    @Test fun lateExpiryCannotDeleteRewardOrRevenueDuringOrAfterPresentation() {
        for (alreadyDismissed in listOf(false, true)) {
            val routes = MaxRewardedRoutes<Any> {}
            val events = mutableListOf<MaxAdEvent>()
            val owner = routes.open(placement, events::add, {}, { fail("Expired an active presentation") })
            val original = Any()
            owner.begin()
            routes.loaded(original, info)
            if (alreadyDismissed) routes.event(original) { MaxAdEvent.Dismissed(it, info) }
            else routes.event(original) { MaxAdEvent.Displayed(it, info) }
            routes.expired(original, Any(), info)
            routes.event(original) { MaxAdEvent.Paid(it, info, MaxAdValue(1, MaxRevenuePrecision.Exact)) }
            if (!alreadyDismissed) routes.event(original) { MaxAdEvent.Dismissed(it, info) }
            routes.event(original) { MaxAdEvent.RewardEarned(it, MaxReward(1, "coin")) }
            assertEquals(1, events.filterIsInstance<MaxAdEvent.Dismissed>().size)
            assertEquals(1, events.filterIsInstance<MaxAdEvent.RewardEarned>().size)
            assertEquals(1, events.filterIsInstance<MaxAdEvent.Paid>().size)
            owner.close()
        }
    }

    @Test fun expirationCannotTransferAnotherPresentationsCreativeToTheReadyOwner() {
        val routes = MaxRewardedRoutes<Any> {}
        val previous = Any()
        val current = Any()
        val priorEvents = mutableListOf<MaxAdEvent>()
        val nextEvents = mutableListOf<MaxAdEvent>()
        val old = routes.open(placement, priorEvents::add, {}, {})
        val fresh = routes.open(placement, nextEvents::add, {}, { fail("Replaced with another owner's ad") })
        old.begin()
        routes.loaded(previous, info)
        routes.event(previous) { MaxAdEvent.Dismissed(it, info) }
        fresh.begin()
        routes.loaded(current, info)
        routes.expired(current, previous, info)
        assertFalse(fresh.isReady)
        routes.event(previous) { MaxAdEvent.RewardEarned(it, MaxReward(1, "coin")) }
        routes.event(previous) { MaxAdEvent.Paid(it, info, MaxAdValue(1, MaxRevenuePrecision.Exact)) }
        assertEquals(1, priorEvents.filterIsInstance<MaxAdEvent.RewardEarned>().size)
        assertEquals(1, priorEvents.filterIsInstance<MaxAdEvent.Paid>().size)
        assertIs<MaxAdEvent.Loaded>(nextEvents.single())
        old.close()
        fresh.close()
    }

    @Test fun abandonedSharedRequestRequiresStableIdleAndANewRequestSignal() = runTest {
        val routes = MaxRewardedRoutes<Any>(keepNativeStateOnEmpty = true) {}
        routes.open(placement, {}, {}, {}).apply { begin(); close() }
        val events = mutableListOf<MaxAdEvent>()
        val next = routes.open(placement, events::add, {}, {})
        assertNull(withTimeoutOrNull(1500) { next.beginSharedRequest { false } })
        var checks = 0
        next.beginSharedRequest { ++checks != 4 }
        assertEquals(9, checks)
        val stale = Any()
        routes.loaded(stale, info)
        routes.failed(MaxAdError(MaxAdErrorKind.Load, "stale failure"))
        assertTrue(events.isEmpty())
        assertFalse(next.isReady)
        routes.requested("unit")
        routes.loaded(stale, info)
        assertIs<MaxAdEvent.LoadFailed>(events.single())
        assertFalse(next.isReady)
        next.beginSharedRequest { true }
        routes.requested("unit")
        routes.loaded(Any(), info)
        assertTrue(next.isReady)
        next.close()
    }

    @Test fun callbackDuringSharedRecoverySettlesOnlyTheAbandonedLoad() = runTest {
        val routes = MaxRewardedRoutes<Any>(keepNativeStateOnEmpty = true) {}
        routes.open(placement, {}, {}, {}).apply { begin(); close() }
        val events = mutableListOf<MaxAdEvent>()
        val next = routes.open(placement, events::add, {}, {})
        val load = async { next.beginSharedRequest { false } }
        kotlinx.coroutines.delay(500)
        routes.failed(MaxAdError(MaxAdErrorKind.Load, "old failure"))
        load.await()
        assertTrue(events.isEmpty())
        routes.loaded(Any(), info)
        assertTrue(next.isReady)
        next.close()
    }

    @Test fun sharedNativeUnitKeepsCancellationAcrossZeroOwnersAndFailure() {
        var idle = 0
        val routes = MaxRewardedRoutes<Any>(keepNativeStateOnEmpty = true) { idle++ }
        val oldEvents = mutableListOf<MaxAdEvent>()
        val first = routes.open(placement, oldEvents::add, {}, {})
        first.begin()
        first.close()
        val nextEvents = mutableListOf<MaxAdEvent>()
        val next = routes.open(placement, nextEvents::add, {}, {})
        assertFailsWith<IllegalStateException> { next.begin() }
        routes.failed(MaxAdError(MaxAdErrorKind.Load, "old network request", -1000))
        assertTrue(oldEvents.isEmpty())
        assertTrue(nextEvents.isEmpty())
        next.begin()
        routes.loaded(Any(), info)
        assertTrue(next.isReady)
        next.close()
        assertEquals(2, idle)
    }

    @Test fun sharedNativeUnitQuarantinesCancelledResultsAndExpirationReplacements() {
        for (loadedBeforeClose in listOf(false, true)) {
            val routes = MaxRewardedRoutes<Any>(keepNativeStateOnEmpty = true) {}
            val old = routes.open(placement, {}, {}, {})
            val cancelled = Any()
            old.begin()
            if (loadedBeforeClose) routes.loaded(cancelled, info)
            old.close()
            val events = mutableListOf<MaxAdEvent>()
            val next = routes.open(placement, events::add, {}, {})
            if (!loadedBeforeClose) {
                assertFailsWith<IllegalStateException> { next.begin() }
                routes.loaded(cancelled, info)
                assertTrue(events.isEmpty())
                assertFalse(next.isReady)
            }
            val replacement = Any()
            routes.expired(cancelled, replacement, info)
            next.begin()
            routes.loaded(replacement, info)
            assertFalse(next.isReady)
            assertIs<MaxAdEvent.LoadFailed>(events.single())
            next.close()
            val reopened = routes.open(placement, events::add, {}, {})
            reopened.begin()
            routes.loaded(replacement, info)
            assertFalse(reopened.isReady)
            reopened.begin()
            routes.loaded(Any(), info)
            assertTrue(reopened.isReady)
            reopened.close()
        }
    }

    @Test fun lateRewardAndRevenueKeepTheirCreativeOwnerAfterRefillAndRetirement() {
        var releases = 0
        val routes = MaxRewardedRoutes<Any> { releases++ }
        val eventsA = mutableListOf<MaxAdEvent>()
        val eventsB = mutableListOf<MaxAdEvent>()
        val a = routes.open(placement, eventsA::add, {}, {})
        val b = routes.open(placement, eventsB::add, {}, {})
        val adA = Any()
        val adB = Any()
        a.begin()
        routes.loaded(adA, info)
        routes.event(adA) { MaxAdEvent.Dismissed(it, info) }
        b.begin()
        routes.loaded(adB, info)
        routes.event(adA) { MaxAdEvent.RewardEarned(it, MaxReward(1, "coin")) }
        routes.event(adA) { MaxAdEvent.Paid(it, info, MaxAdValue(1, MaxRevenuePrecision.Exact)) }
        assertTrue(b.isReady)
        assertEquals(1, eventsA.filterIsInstance<MaxAdEvent.RewardEarned>().size)
        assertEquals(1, eventsA.filterIsInstance<MaxAdEvent.Paid>().size)
        assertEquals(1, eventsB.size)
        a.close()
        routes.event(adA) { MaxAdEvent.RewardEarned(it, MaxReward(1, "coin")) }
        assertEquals(0, releases)
        assertTrue(b.isReady)
        b.close()
        b.close()
        assertEquals(1, releases)
    }

    @Test fun cancelledRequestTombstoneRejectsItsLateResultBeforeSuccessorCanStart() {
        val routes = MaxRewardedRoutes<Any> {}
        val first = routes.open(placement, {}, {}, {})
        val secondEvents = mutableListOf<MaxAdEvent>()
        val second = routes.open(placement, secondEvents::add, {}, {})
        first.begin()
        first.close()
        assertFailsWith<IllegalStateException> { second.begin() }
        val cancelledCreative = Any()
        routes.loaded(cancelledCreative, info)
        assertFalse(second.isReady)
        assertTrue(secondEvents.isEmpty())
        second.begin()
        routes.loaded(cancelledCreative, info)
        assertFalse(second.isReady)
        assertIs<MaxAdEvent.LoadFailed>(secondEvents.single())
        second.begin()
        routes.loaded(Any(), info)
        assertTrue(second.isReady)
        assertEquals(2, secondEvents.size)
        second.close()
    }

    @Test fun expirationAndLoadFailureAffectOnlyTheirCurrentOwner() {
        val routes = MaxRewardedRoutes<Any> {}
        val events = mutableListOf<MaxAdEvent>()
        val expired = mutableListOf<MaxAdInfo>()
        val owner = routes.open(placement, events::add, {}, expired::add)
        owner.begin()
        routes.failed(MaxAdError(MaxAdErrorKind.Load, "network", -1000))
        owner.begin()
        val previous = Any()
        val replacement = Any()
        routes.loaded(previous, info)
        routes.expired(previous, replacement, info)
        routes.event(previous) { MaxAdEvent.RewardEarned(it, MaxReward(1, "stale")) }
        assertEquals(1, expired.size)
        assertEquals(2, events.size)
        assertTrue(owner.isReady)
        owner.close()
    }
}
