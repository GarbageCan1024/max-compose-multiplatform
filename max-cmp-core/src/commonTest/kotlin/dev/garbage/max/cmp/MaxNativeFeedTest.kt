package dev.garbage.max.cmp

import dev.garbage.max.cmp.nativead.MaxNativeTemplates
import dev.garbage.max.cmp.nativead.NativeLayoutAssets
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MaxNativeFeedTest {
    @Test fun synchronousReadyObserverCanCloseWithoutReleasingCapacityTwice() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val source = FakeInventory {}
        val manager = MaxNativeFeedManager(
            1, 1, dispatcher, backgroundScope, MutableStateFlow(true), MutableStateFlow(0L),
        ) { _, _, _ -> source }
        val session = manager.open(placement)
        val closer = backgroundScope.launch(dispatcher) {
            session.state.first { it["a"] is MaxNativeSlotState.Ready }
            session.close()
        }
        session.updateWindow(MaxNativeFeedWindow(listOf("a")))
        runCurrent()
        val creative = source.complete(1)
        runCurrent()
        assertTrue(closer.isCompleted)
        assertTrue(creative.closed)
        assertEquals(MaxNativeFeedInventoryState(0, 0, 0), manager.state.value)
    }

    @Test fun cancelledSuccessorDoesNotRevokeAnActiveHost() = runTest {
        val fixture = fixture()
        val callbacks = mutableListOf<String>()
        val session = fixture.manager.session("home", placement) { callbacks += "first" }
        val first = session.attachHost()
        val second = fixture.manager.session("home", placement) { callbacks += "next" }
        val next = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { second.attachHost() }
        async { next.cancel() }.await()
        next.join()
        assertTrue(next.isCancelled)
        assertTrue(first.isCurrent.value)
        assertEquals(MaxNativeFeedStatus.Active, session.status.value)
        first.updateWindow(MaxNativeFeedWindow(listOf("a")))
        assertIs<MaxNativeSlotState.Loading>(session.state.value["a"])
        runCurrent()
        val source = fixture.sources.single()
        source.emit(MaxAdEvent.Expired(placement.id))
        first.close()
        source.emit(MaxAdEvent.Expired(placement.id))
        assertEquals(listOf("first"), callbacks)
        session.close()
    }

    @Test fun accountChangeBeforeDispatchStartsOnlyTheNewFeedRequest() = runTest {
        val fixture = fixture(reuse = false)
        val session = fixture.manager.open(placement)
        runCurrent()
        withContext(fixture.manager.dispatcher) {
            session.updateWindow(MaxNativeFeedWindow(listOf("a")))
            fixture.revision.value++
        }
        runCurrent()
        assertEquals(1, fixture.sources.sumOf { it.requests })
        assertEquals(1, fixture.manager.state.value.loading)
        session.close()
    }

    @Test fun nativeAttachmentMustStillOwnTheCurrentInventory() = runTest {
        for (revokePermission in listOf(false, true)) {
            val fixture = fixture()
            val session = fixture.manager.open(placement)
            session.updateWindow(MaxNativeFeedWindow(listOf("a")))
            runCurrent()
            val creative = fixture.sources.single().complete(1)
            runCurrent()
            val lease = checkNotNull(session.mount("a"))
            assertTrue(lease.claimPlatformBinding("layout", 0L))
            lease.boundPlatformView = Any()
            withContext(fixture.manager.dispatcher) {
                if (revokePermission) fixture.permission.value = false else fixture.revision.value++
                lease.reportRenderResult()
                assertFalse(session.state.value["a"] is MaxNativeSlotState.Mounted)
                assertTrue(creative.closed)
            }
            session.close()
        }
    }

    @OptIn(MaxPlatformViewApi::class)
    @Test fun cancelledRecoveryCannotCloseANewerHostOfTheSameKey() = runTest {
        val manager = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 0)).manager
        val first = manager.session("feed", placement)
        val old = first.attachHost()
        old.setActive(false)
        manager.session("other", placement).setActive(false)
        val pending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { old.reopenAfterEviction {} }
        val newer = async(manager.dispatcher) { manager.session("feed", placement).attachHost() }
        async { pending.cancel() }.await()
        pending.join()
        runCurrent()
        assertTrue(pending.isCancelled)
        assertTrue(newer.await().isCurrent.value)
        manager.closeSession("feed")
        manager.closeSession("other")
    }

    @OptIn(MaxPlatformViewApi::class)
    @Test fun destroyingALeaseWakesAnExistingExpirationWaiter() = runTest {
        val lease = MaxNativeLease(FakeCreative(1), 1.hours, 0L)
        val waiter = backgroundScope.launch { lease.awaitVendorExpiration() }
        runCurrent()
        assertFalse(waiter.isCompleted)
        lease.destroy()
        runCurrent()
        assertTrue(waiter.isCompleted)
        assertFalse(waiter.isCancelled)
    }

    @Test fun leavingBeforeNativeAttachmentDoesNotConsumeTheSlotInEitherDisposalOrder() = runTest {
        for (platformFirst in listOf(false, true)) {
            val fixture = fixture()
            val session = fixture.manager.open(placement)
            val window = MaxNativeFeedWindow(listOf("a"))
            session.updateWindow(window)
            runCurrent()
            val creative = fixture.sources.single().complete(1)
            runCurrent()
            val lease = checkNotNull(session.mount("a"))
            assertTrue(lease.claimPlatformBinding("layout", 0L))
            lease.boundPlatformView = Any()
            if (platformFirst) lease.releasePlatformBinding()
            session.release("a", lease)
            if (!platformFirst) lease.releasePlatformBinding()
            session.updateWindow(MaxNativeFeedWindow(emptyList(), retained = listOf("a")))
            session.updateWindow(window)
            runCurrent()
            assertTrue(creative.closed)
            assertIs<MaxNativeSlotState.Loading>(session.state.value["a"])
            session.close()
        }
    }

    @OptIn(MaxPlatformViewApi::class)
    @Test fun retainedViewFollowsOnlyTheLatestHostLifetimeAfterLeavingComposition() = runTest {
        val fixture = fixture()
        val session = fixture.manager.session("screen", placement)
        val first = session.attachHost()
        first.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        val creative = fixture.sources.single().complete(1)
        runCurrent()
        val lease = checkNotNull(session.mount("slot"))
        val oldDestroyed = kotlinx.coroutines.CompletableDeferred<Unit>()
        lease.observeHostDestruction { oldDestroyed.await() }
        assertTrue(lease.claimPlatformBinding("layout", revision = 0))
        lease.boundPlatformView = Any()
        lease.reportRenderResult()
        first.close()
        session.release("slot", lease)
        lease.releasePlatformBinding()
        runCurrent()
        val successor = session.attachHost()
        successor.setActive(true)
        assertSame(lease, session.mount("slot"))
        val newDestroyed = kotlinx.coroutines.CompletableDeferred<Unit>()
        lease.observeHostDestruction { newDestroyed.await() }
        assertTrue(lease.claimPlatformBinding("layout", revision = 0))
        lease.reportRenderResult()
        oldDestroyed.complete(Unit)
        runCurrent()
        assertFalse(creative.closed)
        successor.close()
        session.release("slot", lease)
        lease.releasePlatformBinding()
        runCurrent()
        assertFalse(creative.closed)
        newDestroyed.complete(Unit)
        runCurrent()
        assertTrue(creative.closed)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
        assertEquals(MaxNativeFeedStatus.Inactive, session.status.value)
        session.close()
    }

    @Test fun cancelledOwnerCanReleaseThenClearAndCloseTheKeyInFinally() = runTest {
        val fixture = fixture()
        val session = fixture.manager.session("screen", placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        val creative = fixture.sources.single().complete(1)
        runCurrent()
        val lease = checkNotNull(session.mount("slot"))
        val owner = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally {
                session.release("slot", lease)
                assertIs<MaxNativeSlotState.Ready>(session.state.value["slot"])
                fixture.manager.clear()
                assertTrue(creative.closed)
                fixture.manager.closeSession("screen")
            }
        }
        owner.cancelAndJoin()
        assertEquals(MaxNativeFeedStatus.Closed, session.status.value)
        assertEquals(0, fixture.manager.state.value.sessions)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
    }

    @OptIn(MaxPlatformViewApi::class)
    @Test fun onlyEvictedOwnerMayReopenOnceWithoutReplacingANewerHost() = runTest {
        for (replace in listOf(false, true)) {
            val manager = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 0)).manager
            val first = manager.session("screen", placement)
            val superseded = first.attachHost()
            val owner = first.attachHost()
            owner.setActive(false)
            manager.session("second", placement).setActive(false)
            assertEquals(MaxNativeFeedStatus.Closed, first.status.value)
            assertNull(superseded.reopenAfterEviction {})
            if (replace) {
                val successor = manager.session("screen", placement).attachHost()
                assertNull(owner.reopenAfterEviction {})
                assertTrue(successor.isCurrent.value)
                manager.closeSession("screen")
                assertNull(successor.reopenAfterEviction {})
            } else {
                val fresh = checkNotNull(owner.reopenAfterEviction {})
                assertNotSame(first, fresh)
                assertEquals(MaxNativeFeedStatus.Active, fresh.status.value)
                fresh.close()
            }
            assertNull(owner.reopenAfterEviction {})
            manager.closeSession("second")
        }
    }

    @Test fun expiredMountedViewRefillsWhenRetainedSlotReturnsToTheViewport() = runTest {
        val fixture = fixture()
        val clock = kotlin.time.TestTimeSource()
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        val creative = fixture.sources.single().complete(1, lifetime = 1.seconds, loadedAt = clock.markNow())
        runCurrent()
        val lease = checkNotNull(session.mount("slot"))
        assertTrue(lease.claimPlatformBinding("layout", revision = 0))
        lease.boundPlatformView = Any()
        lease.reportRenderResult()
        clock += 2.seconds
        advanceTimeBy(2.seconds)
        runCurrent()
        assertFalse(creative.closed)
        session.updateWindow(MaxNativeFeedWindow(emptyList(), retained = listOf("slot")))
        session.release("slot", lease)
        lease.releasePlatformBinding()
        assertTrue(creative.closed)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        assertEquals(MaxNativeSlotState.Loading, session.state.value["slot"])
        fixture.sources.single().complete(2)
        runCurrent()
        assertEquals(2L, session.mount("slot")?.info?.ad?.instanceId)
        session.close()
    }

    @Test fun simultaneousCancelledDeliveriesReleaseOnlyTheirOwnClaims() = runTest {
        val manager = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 1)).manager
        for (keepLast in listOf(false, true)) {
            val deliveries = List(3) {
                async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    manager.session("shared", placement)
                }
            }
            async { deliveries.take(if (keepLast) 2 else 3).forEach { it.cancel() } }.await()
            deliveries.forEach { it.join() }
            if (keepLast) {
                val active = deliveries.last().await()
                assertEquals(MaxNativeFeedStatus.Active, active.status.value)
                assertSame(active, manager.session("shared", placement))
                active.close()
            }
            assertEquals(0, manager.state.value.sessions)
        }
    }

    @Test fun cancellationDuringHostHandoffReleasesTheBinding() = runTest {
        val manager = fixture().manager
        val session = manager.session("home", placement)
        val pending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { session.attachHost() }
        async { pending.cancel() }.await()
        pending.join()
        assertTrue(pending.isCancelled)
        assertEquals(MaxNativeFeedStatus.Inactive, session.status.value)
        assertTrue(session.canReplace)
        session.close()
    }

    @Test fun restoringOldestParkedSessionCannotEvictTheRestoringHost() = runTest {
        val manager = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 1)).manager
        val first = manager.session("first", placement)
        val host = first.attachHost()
        host.setActive(false)
        val second = manager.session("second", placement)
        second.setActive(false)
        assertEquals(MaxNativeFeedStatus.Parked, first.status.value)
        host.setActive(true)
        host.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        assertTrue(host.isCurrent.value)
        assertSame(first, manager.session("first", placement))
        assertEquals(MaxNativeFeedStatus.Active, first.status.value)
        assertIs<MaxNativeSlotState.Loading>(first.state.value["visible"])
        assertEquals(MaxNativeFeedStatus.Parked, second.status.value)
        first.close()
        second.close()
        runCurrent()
        assertEquals(0, manager.state.value.sessions)
        assertEquals(0, manager.state.value.parkedSessions)
        manager.open(placement).close()
    }

    @Test fun waitingActiveHandleTakesCapacityBeforeParkedRegistryTrimming() = runTest {
        val manager = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 0)).manager
        val first = manager.session("first", placement)
        val host = first.attachHost()
        host.setActive(false)
        val other = manager.session("second", placement)
        host.setActive(true)
        host.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        assertEquals(MaxNativeFeedStatus.Parked, first.status.value)
        other.setActive(false)
        runCurrent()
        assertTrue(host.isCurrent.value)
        assertEquals(MaxNativeFeedStatus.Active, first.status.value)
        assertEquals(MaxNativeFeedStatus.Parked, other.status.value)
        assertIs<MaxNativeSlotState.Loading>(first.state.value["visible"])
        assertEquals(1, manager.state.value.sessions)
        assertEquals(1, manager.state.value.parkedSessions)
        first.close()
        other.close()
    }

    @Test fun cancelledOwnerReleasesItsBindingAndListenerFromFinally() = runTest {
        val fixture = fixture()
        var callbacks = 0
        val feed = fixture.manager.session("screen", placement) { callbacks++ }
        val binding = feed.attachHost()
        binding.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        val inventory = fixture.sources.single()
        val owner = launch {
            try {
                awaitCancellation()
            } finally {
                binding.close()
            }
        }
        runCurrent()
        val event = MaxAdEvent.Expired(placement.id)
        inventory.emit(event)
        owner.cancelAndJoin()
        inventory.emit(event)
        assertFalse(binding.isCurrent.value)
        assertEquals(MaxNativeFeedStatus.Inactive, feed.status.value)
        assertEquals(1, callbacks)
        feed.close()
    }

    @Test fun detachedListenerIsReleasedWithoutClearingTheNextDelivery() = runTest {
        val fixture = fixture()
        val events = mutableListOf<String>()
        val feed = fixture.manager.session("screen", placement) { events += "first" }
        val host = feed.attachHost()
        host.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        val inventory = fixture.sources.single()
        inventory.complete(1)
        runCurrent()
        val event = MaxAdEvent.Expired(placement.id)
        inventory.emit(event)
        host.close()
        inventory.emit(event)
        assertEquals(listOf("first"), events)

        val second = fixture.manager.session("screen", placement) { events += "second" }.attachHost()
        val next = fixture.manager.session("screen", placement) { events += "next" }
        second.close()
        val current = next.attachHost()
        inventory.emit(event)
        current.close()
        inventory.emit(event)
        assertEquals(listOf("first", "next"), events)
        feed.close()
    }

    @Test fun cancelledKeyedDeliveryOnlyClosesAnUndeliveredNewSession() = runTest {
        val manager = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 1)).manager
        suspend fun cancelDelivery() {
            val pending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                manager.session("first", placement)
            }
            // Cancel after creation on the manager dispatcher but before the caller resumes.
            async { pending.cancel() }.await()
            pending.join()
            assertTrue(pending.isCancelled)
        }
        cancelDelivery()
        assertEquals(0, manager.state.value.sessions)
        val first = manager.session("first", placement)
        val host = first.attachHost()
        cancelDelivery()
        assertTrue(host.isCurrent.value)
        assertSame(first, manager.session("first", placement))
        first.close()
    }

    @Test fun detachedKeyAcceptsPolicyChangesAndRejectsInvalidRetentionWithoutLosingTheSession() = runTest {
        val manager = fixture().manager
        val original = manager.session("timeline", placement)
        original.attachHost().close()
        assertFailsWith<IllegalArgumentException> {
            manager.session("timeline", placement, retention = MaxNativeRetentionPolicy(inactiveAds = 100))
        }
        assertSame(original, manager.session("timeline", placement))
        val next = manager.session("timeline", placement, retention = MaxNativeRetentionPolicy(inactiveAds = 0))
        assertEquals(MaxNativeFeedStatus.Closed, original.status.value)
        assertNotSame(original, next)
        next.close()
    }

    @Test fun changedUnitReplacesDetachedSessionButCannotStealAnAttachedFeed() = runTest {
        val manager = fixture().manager
        val original = manager.session("home", placement)
        val host = original.attachHost()
        val replacement = placement.copy(adUnitIds = MaxAdUnitIds("new-android", "new-ios"))
        host.setActive(false)
        assertFailsWith<IllegalArgumentException> { manager.session("home", replacement) }
        assertSame(original, manager.session("home", placement))
        host.close()
        assertEquals(MaxNativeFeedStatus.Inactive, original.status.value)
        val next = manager.session("home", replacement)
        assertNotSame(original, next)
        assertEquals(MaxNativeFeedStatus.Closed, original.status.value)
        assertSame(next, manager.session("home", replacement))
        assertEquals(1, manager.state.value.sessions)
        next.close()
    }

    @Test
    fun visibleSlotsPreemptAnotherFeedsPrefetchAndRespectSharedLimits() = runTest {
        val fixture = fixture()
        val first = fixture.manager.open(placement)
        val second = fixture.manager.open(placement.copy(id = "other"))
        first.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("prefetch")))
        runCurrent()
        assertEquals(MaxNativeFeedInventoryState(2, 0, 1), fixture.manager.state.value)
        val unused = fixture.sources[0].complete(1)
        runCurrent()
        assertIs<MaxNativeSlotState.Prefetched>(first.state.value["prefetch"])

        second.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        assertTrue(unused.closed)
        assertEquals(MaxNativeSlotState.Waiting, first.state.value["prefetch"])
        assertEquals(MaxNativeSlotState.Loading, second.state.value["visible"])
        val active = fixture.sources[1].complete(2)
        runCurrent()
        val lease = second.mount("visible")
        assertTrue(lease?.info?.ad?.instanceId == 2L)
        assertNull(second.mount("visible"))
        assertEquals(MaxNativeFeedInventoryState(2, 1, 0), fixture.manager.state.value)
        checkNotNull(lease).reportRenderResult()
        second.release("visible", lease)
        runCurrent()
        assertTrue(active.closed)
        assertEquals(MaxNativeSlotState.Consumed, second.state.value["visible"])
        assertEquals(MaxNativeSlotState.Loading, first.state.value["prefetch"])
        first.close()
        second.close()
        fixture.manager.clear()
        runCurrent()
        assertEquals(MaxNativeFeedInventoryState(0, 0, 0), fixture.manager.state.value)
    }

    @Test
    fun windowReusesUnmountedAdAndPrivacyRevisionReleasesIt() = runTest {
        val fixture = fixture()
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("old")))
        runCurrent()
        val unused = fixture.sources.single().complete(5)
        runCurrent()
        session.updateWindow(MaxNativeFeedWindow(listOf("next"), listOf("old")))
        runCurrent()
        val lease = checkNotNull(session.mount("next"))
        assertSame(unused.info, lease.info)
        assertFalse(unused.closed)
        assertEquals(1, fixture.sources.single().requests)
        fixture.revision.value++
        runCurrent()
        assertTrue(unused.closed)
        assertEquals(MaxNativeSlotState.Loading, session.state.value["next"])
        session.close()
        fixture.manager.clear()
        runCurrent()
        assertEquals(0, fixture.manager.state.value.loading)
    }

    @Test
    fun changingWindowCancelsRemovedLoadAndReportsFailureForCurrentSlot() = runTest {
        val fixture = fixture()
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("old")))
        runCurrent()
        val source = fixture.sources.single()
        session.updateWindow(MaxNativeFeedWindow(listOf("new")))
        runCurrent()
        assertEquals(1, source.clears)
        assertEquals(2, source.requests)
        assertNull(session.state.value["old"])
        val error = MaxAdError(MaxAdErrorKind.Load, "No fill", 204)
        source.results.send(null to error)
        runCurrent()
        assertEquals(MaxNativeSlotState.Failed(error), session.state.value["new"])
        session.retryFailed()
        runCurrent()
        assertEquals(MaxNativeSlotState.Loading, session.state.value["new"])
        session.setActive(false)
        runCurrent()
        assertTrue(session.state.value.isEmpty())
        session.close()
        runCurrent()
    }

    @Test
    fun vendorExpirationReplacesTheMountedCreative() = runTest {
        val fixture = fixture()
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        val first = fixture.sources.single().complete(1)
        runCurrent()
        checkNotNull(session.mount("visible")).reportRenderResult()
        first.vendorExpired.value = true
        runCurrent()
        assertTrue(first.closed)
        assertEquals(MaxNativeSlotState.Loading, session.state.value["visible"])
        fixture.sources.single().complete(2)
        runCurrent()
        assertEquals(2L, session.mount("visible")?.info?.ad?.instanceId)
        session.close()
        runCurrent()
    }

    @Test
    fun reportsMountedOnlyAfterTheNativeViewAttaches() = runTest {
        val fixture = fixture()
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        val creative = fixture.sources.single().complete(7)
        runCurrent()
        assertNull(session.mount("slot") { false })
        assertIs<MaxNativeSlotState.Ready>(session.state.value["slot"])
        val reserved = checkNotNull(session.mount("slot"))
        assertIs<MaxNativeSlotState.Reserved>(session.state.value["slot"])
        session.release("slot", reserved)
        assertFalse(creative.closed)
        assertIs<MaxNativeSlotState.Ready>(session.state.value["slot"])
        val mounted = checkNotNull(session.mount("slot"))
        mounted.reportRenderResult()
        assertIs<MaxNativeSlotState.Mounted>(session.state.value["slot"])
        session.close()
    }

    @Test
    fun failedNativeBindingReleasesTheInventory() = runTest {
        val fixture = fixture()
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        val creative = fixture.sources.single().complete(8)
        runCurrent()
        val lease = checkNotNull(session.mount("slot"))
        val error = MaxAdError(MaxAdErrorKind.Display, "Cannot bind")
        lease.reportRenderResult(error)
        assertEquals(MaxNativeSlotState.Failed(error), session.state.value["slot"])
        assertTrue(creative.closed)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
        session.close()
    }

    @Test
    fun reusesAnUnmountedAdAcrossSessionsWithMatchingPlacement() = runTest {
        val fixture = fixture()
        val donor = fixture.manager.open(placement)
        val recipient = fixture.manager.open(placement)
        donor.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("prefetch")))
        runCurrent()
        val ad = fixture.sources.single().complete(9)
        runCurrent()
        recipient.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        runCurrent()
        assertSame(ad.info, recipient.mount("visible")?.info)
        assertFalse(ad.closed)
        assertEquals(1, fixture.sources.size)
        donor.close()
        assertFalse(ad.closed)
        recipient.close()
        assertTrue(ad.closed)
    }

    @Test
    fun placementOverrideRetainsOnlyMatchingInventoryAndCriticalPressureClearsIt() = runTest {
        val fixture = fixture()
        val override = placement.copy(id = "override", adUnitIds = MaxAdUnitIds("second-android", "second-ios"))
        val session = fixture.manager.open(placement, MaxNativePoolPolicy(), MaxNativeRetentionPolicy(inactiveAds = 1))
        session.updateWindow(MaxNativeFeedWindow(emptyList(), prefetch = listOf("slot"), placements = mapOf("slot" to override)))
        runCurrent()
        assertEquals(listOf(override), fixture.placements)
        val first = fixture.sources.single().complete(10)
        runCurrent()
        session.updateWindow(MaxNativeFeedWindow(emptyList(), retained = listOf("slot"), placements = mapOf("slot" to override)))
        session.setActive(false)
        assertIs<MaxNativeSlotState.Retained>(session.state.value["slot"])
        assertFalse(first.closed)
        fixture.manager.setMemoryPressure(MaxNativeMemoryPressure.Critical)
        assertTrue(first.closed)
        session.setActive(true)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        assertEquals(listOf(override), fixture.placements)
        fixture.manager.setMemoryPressure(MaxNativeMemoryPressure.Normal)
        runCurrent()
        assertEquals(listOf(override, placement), fixture.placements)
        session.close()
    }

    @Test
    fun keyedSessionReattachesTheSameNativeViewForTheSameSlot() = runTest {
        val fixture = fixture()
        val session = fixture.manager.session("feed", placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        runCurrent()
        val creative = fixture.sources.single().complete(11)
        runCurrent()
        val lease = checkNotNull(session.mount("slot"))
        assertTrue(lease.claimPlatformBinding(MaxNativeTemplates.medium(), revision = 0))
        val view = Any()
        lease.boundPlatformView = view
        lease.reportRenderResult()
        session.updateWindow(MaxNativeFeedWindow(emptyList(), retained = listOf("slot")))
        session.setActive(false)
        session.release("slot", lease)
        lease.releasePlatformBinding()
        assertFalse(creative.closed)
        assertIs<MaxNativeSlotState.Retained>(session.state.value["slot"])
        val restored = fixture.manager.session("feed", placement)
        assertSame(session, restored)
        restored.updateWindow(MaxNativeFeedWindow(listOf("slot")))
        restored.setActive(true)
        val remount = checkNotNull(restored.mount("slot"))
        assertSame(lease, remount)
        assertSame(view, remount.boundPlatformView)
        assertTrue(remount.claimPlatformBinding(MaxNativeTemplates.medium(), revision = 0))
        remount.reportRenderResult()
        fixture.manager.clear()
        assertTrue(creative.closed)
        assertTrue(restored.state.value.isEmpty())
        fixture.manager.closeSession("feed")
        assertEquals(0, fixture.manager.state.value.sessions)
    }

    @Test
    fun retainedViewCannotSwitchLayoutsOrMoveToAnIncompatibleHost() = runTest {
        for (sameHost in listOf(true, false)) {
            val creative = FakeCreative(12)
            val lease = MaxNativeLease(creative, 1.hours, 0L)
            lease.retainPlatformView = true
            assertTrue(lease.claimPlatformBinding(MaxNativeTemplates.compact(), revision = 0))
            lease.boundPlatformView = Any()
            lease.releasePlatformBinding()
            var failure: MaxAdError? = null
            lease.renderResult = { failure = it }
            val layout = if (sameHost) MaxNativeTemplates.medium() else MaxNativeTemplates.compact()
            assertFalse(lease.claimPlatformBinding(layout, revision = 0, compatibleHost = sameHost))
            assertEquals(MaxAdErrorKind.NotReady, failure?.kind)
            assertTrue(creative.closed)
        }
    }

    @Test
    fun hostPressureRemainsAfterTheSystemReturnsToNormal() = runTest {
        val fixture = fixture()
        fixture.manager.setMemoryPressure(MaxNativeMemoryPressure.Moderate)
        fixture.manager.reportSystemMemoryPressure(MaxNativeMemoryPressure.Critical)
        runCurrent()
        assertEquals(MaxNativeMemoryPressure.Critical, fixture.manager.memoryPressure.value)
        fixture.manager.reportSystemMemoryPressure(MaxNativeMemoryPressure.Normal)
        runCurrent()
        assertEquals(MaxNativeMemoryPressure.Moderate, fixture.manager.memoryPressure.value)
    }

    @Test
    fun reapsTheOldestInactiveSessionAndExpiresTheNextByTtl() = runTest {
        val fixture = fixture(limits = MaxNativeFeedLimits(maxInactiveSessions = 1, maxSessions = 2, inactiveTtl = 2.seconds))
        val first = fixture.manager.session("first", placement)
        val second = fixture.manager.session("second", placement)
        assertFailsWith<MaxNativeFeedCapacityException> { fixture.manager.open(placement) }
        first.setActive(false)
        second.setActive(false)
        assertEquals(1, fixture.manager.state.value.sessions)
        val reopened = fixture.manager.session("first", placement)
        assertSame(first, reopened)
        assertEquals(MaxNativeFeedStatus.Parked, reopened.status.value)
        reopened.setActive(true)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(1, fixture.manager.state.value.sessions)
        reopened.close()
    }

    @Test
    fun oldHostCannotPauseTheNewKeyedHostOrOverwriteItsWindow() = runTest {
        val fixture = fixture()
        val session = fixture.manager.session("shared-key", placement)
        val first = session.attachHost()
        first.updateWindow(MaxNativeFeedWindow(listOf("old")))
        val second = session.attachHost()
        assertFalse(first.isCurrent.value)
        second.updateWindow(MaxNativeFeedWindow(listOf("current")))
        first.updateWindow(MaxNativeFeedWindow(emptyList()))
        first.setActive(false)
        first.close()
        runCurrent()
        assertIs<MaxNativeSlotState.Loading>(session.state.value["current"])
        assertTrue(second.isCurrent.value)
        second.close()
        assertTrue(session.state.value.isEmpty())
        session.close()
    }

    @Test
    fun reusesReadyAdsEvenWhenAllNativeRequestsAreBusy() = runTest {
        val fixture = fixture(maximumAds = 3, limits = MaxNativeFeedLimits(speculativeAds = 2))
        val donor = fixture.manager.open(placement)
        val occupied = fixture.manager.open(placement.copy(id = "different"))
        val recipient = fixture.manager.open(placement)
        donor.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("ready")))
        runCurrent()
        val unused = fixture.sources.single().complete(20)
        runCurrent()
        occupied.updateWindow(MaxNativeFeedWindow(listOf("slow")))
        runCurrent()
        assertEquals(1, fixture.manager.state.value.loading)
        recipient.updateWindow(MaxNativeFeedWindow(listOf("visible")))
        assertEquals(1, fixture.manager.state.value.loading)
        assertSame(unused.info, recipient.mount("visible")?.info)
        donor.close()
        occupied.close()
        recipient.close()
    }

    @Test
    fun reusesClosedSessionsUnboundInventoryAndDropsItOnConsentRevision() = runTest {
        val fixture = fixture()
        val donor = fixture.manager.open(placement)
        donor.updateWindow(MaxNativeFeedWindow(listOf("donor")))
        runCurrent()
        val unused = fixture.sources.single().complete(24)
        runCurrent()
        donor.close()
        assertFalse(unused.closed)
        val recipient = fixture.manager.open(placement)
        recipient.updateWindow(MaxNativeFeedWindow(listOf("recipient")))
        assertIs<MaxNativeSlotState.Ready>(recipient.state.value["recipient"])
        assertEquals(1, fixture.sources.size)
        recipient.close()
        assertFalse(unused.closed)
        fixture.revision.value++
        runCurrent()
        assertTrue(unused.closed)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
    }

    @Test
    fun inFlightPrefetchCanFillANewVisibleSlotInTheSameSession() = runTest {
        val fixture = fixture()
        val session = fixture.manager.open(placement, MaxNativePoolPolicy(capacity = 1))
        session.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("prefetch")))
        runCurrent()
        session.updateWindow(MaxNativeFeedWindow(listOf("visible"), listOf("prefetch")))
        val ready = fixture.sources.single().complete(27)
        runCurrent()
        assertSame(ready.info, session.mount("visible")?.info)
        assertEquals(1, fixture.sources.single().requests)
        session.close()
    }

    @Test
    fun zeroSpeculationKeepsUnshownCacheAvailableForVisibleSlots() = runTest {
        val fixture = fixture(limits = MaxNativeFeedLimits(speculativeAds = 0))
        val donor = fixture.manager.open(placement)
        donor.updateWindow(MaxNativeFeedWindow(listOf("ready")))
        runCurrent()
        val cached = fixture.sources.single().complete(28)
        runCurrent()
        donor.close()
        val recipient = fixture.manager.open(placement)
        recipient.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("future")))
        assertFalse(cached.closed)
        recipient.updateWindow(MaxNativeFeedWindow(listOf("future")))
        assertSame(cached.info, recipient.mount("future")?.info)
        recipient.close()
    }

    @Test
    fun softBudgetLeavesCapacityForVisibleSlots() = runTest {
        val fixture = fixture(maximumAds = 3, limits = MaxNativeFeedLimits(speculativeAds = 1))
        val feed = fixture.manager.open(placement)
        feed.updateWindow(MaxNativeFeedWindow(emptyList(), listOf("first", "second")))
        runCurrent()
        fixture.sources.single().complete(26)
        runCurrent()
        assertIs<MaxNativeSlotState.Waiting>(feed.state.value["second"])
        feed.updateWindow(MaxNativeFeedWindow(listOf("second"), listOf("first")))
        assertIs<MaxNativeSlotState.Ready>(feed.state.value["second"])
        feed.close()
        fixture.manager.clear()
    }

    private suspend fun TestScope.fixture(maximumAds: Int = 1, limits: MaxNativeFeedLimits = MaxNativeFeedLimits(), reuse: Boolean = true): Fixture {
        val revision = MutableStateFlow(0L)
        val permission = MutableStateFlow(true)
        val inventories = mutableListOf<FakeInventory>()
        val placements = mutableListOf<MaxPlacement>()
        val manager = MaxNativeFeedManager(
            maximumAds, 1, StandardTestDispatcher(testScheduler), backgroundScope, permission, revision, limits,
        ) { placement, _, emit ->
            placements.add(placement)
            FakeInventory(emit).also(inventories::add)
        }
        manager.setReuseUnshownAds(reuse)
        return Fixture(manager, revision, permission, inventories, placements)
    }

    @Test
    fun attachedInactiveSessionParksAndRestoresTheSameHandleAndHost() = runTest {
        val fixture = fixture(limits = MaxNativeFeedLimits(maxInactiveSessions = 0))
        val session = fixture.manager.session("tab", placement, retention = MaxNativeRetentionPolicy(inactiveAds = 1))
        val binding = session.attachHost()
        binding.updateWindow(MaxNativeFeedWindow(listOf("one")))
        runCurrent()
        val old = fixture.sources.single().complete(41)
        runCurrent()
        binding.setActive(false)
        runCurrent()
        assertTrue(old.closed)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
        assertEquals(MaxNativeFeedStatus.Parked, session.status.value)
        assertTrue(binding.isCurrent.value)
        assertSame(session, fixture.manager.session("tab", placement, retention = MaxNativeRetentionPolicy(inactiveAds = 1)))
        binding.setActive(true)
        runCurrent()
        assertEquals(MaxNativeFeedStatus.Active, session.status.value)
        assertIs<MaxNativeSlotState.Loading>(session.state.value["one"])
        fixture.sources.last().complete(42)
        runCurrent()
        assertIs<MaxNativeSlotState.Ready>(session.state.value["one"])
        session.close()
    }

    @Test
    fun ttlReapsAttachedInactiveHostAndResumeWaitsForCapacity() = runTest {
        val fixture = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 1, inactiveTtl = 1.seconds))
        val session = fixture.manager.session("tab", placement)
        val binding = session.attachHost()
        binding.setActive(false)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(MaxNativeFeedStatus.Parked, session.status.value)
        val other = fixture.manager.open(placement)
        binding.setActive(true)
        binding.updateWindow(MaxNativeFeedWindow(listOf("resume")))
        assertEquals(MaxNativeFeedStatus.Parked, session.status.value)
        other.close()
        runCurrent()
        assertTrue(binding.isCurrent.value)
        assertEquals(MaxNativeFeedStatus.Active, session.status.value)
        assertIs<MaxNativeSlotState.Loading>(session.state.value["resume"])
        session.close()
    }

    @Test
    fun metadataTagsDoNotChangeKeyedSessionIdentityOrReusableInventory() = runTest {
        val fixture = fixture()
        val first = fixture.manager.session("tagged", placement, MaxNativePoolPolicy(loadTag = "screen-a"))
        assertSame(first, fixture.manager.session("tagged", placement, MaxNativePoolPolicy(loadTag = "screen-b")))
        first.updateWindow(MaxNativeFeedWindow(listOf("one")))
        runCurrent()
        fixture.sources.single().complete(43)
        runCurrent()
        first.close()
        val second = fixture.manager.open(placement, MaxNativePoolPolicy(loadTag = "screen-c"))
        second.updateWindow(MaxNativeFeedWindow(listOf("two")))
        assertIs<MaxNativeSlotState.Ready>(second.state.value["two"])
        second.close()
    }

    @Test
    fun parkedHandleRegistryIsBoundedAndExplicitCloseRevokesOwnership() = runTest {
        val fixture = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 0))
        val first = fixture.manager.session("one", placement)
        val oldHost = first.attachHost()
        oldHost.setActive(false)
        val second = fixture.manager.session("two", placement)
        second.setActive(false)
        assertEquals(MaxNativeFeedStatus.Closed, first.status.value)
        assertFalse(oldHost.isCurrent.value)
        first.setActive(true)
        assertEquals(MaxNativeFeedStatus.Closed, first.status.value)
        assertEquals(MaxNativeFeedStatus.Parked, second.status.value)
        fixture.manager.closeSession("two")
        assertEquals(MaxNativeFeedStatus.Closed, second.status.value)
    }

    @Test
    fun capacityWaiterWakesWhenAnAttachedSessionBecomesInactiveWithoutInventory() = runTest {
        val fixture = fixture(limits = MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 1))
        val old = fixture.manager.session("old", placement)
        val binding = old.attachHost()
        val waiter = async { fixture.manager.awaitCapacity() }
        runCurrent()
        assertFalse(waiter.isCompleted)
        binding.setActive(false)
        runCurrent()
        assertTrue(waiter.isCompleted)
        val next = fixture.manager.open(placement)
        assertEquals(MaxNativeFeedStatus.Parked, old.status.value)
        old.close()
        next.close()
    }

    @Test
    fun lateUnshownCreativeSurvivesAnAbandonedSlotAndClosedSession() = runTest {
        val fixture = fixture(maximumAds = 3)
        val donor = fixture.manager.open(placement)
        donor.updateWindow(MaxNativeFeedWindow(listOf("gone")))
        runCurrent()
        donor.updateWindow(MaxNativeFeedWindow(emptyList()))
        donor.close()
        runCurrent()
        val late = fixture.sources.single().complete(60)
        runCurrent()
        assertFalse(late.closed)
        val receiver = fixture.manager.open(placement)
        receiver.updateWindow(MaxNativeFeedWindow(listOf("new")))
        assertEquals(1, fixture.sources.single().requests)
        assertSame(late.info, assertIs<MaxNativeSlotState.Ready>(receiver.state.value["new"]).info)
        receiver.close()
        fixture.manager.clear()
        assertTrue(late.closed)
    }

    @Test
    fun disablingReuseDrainsCacheAndCancelsAbandonedLoadsWithoutRevivingThem() = runTest {
        val fixture = fixture(maximumAds = 3, reuse = false)
        val controls: MaxNativeFeedControls = fixture.manager
        assertFalse(controls.reuseUnshownAds.value)
        controls.setReuseUnshownAds(true)
        val feed = controls.session("feed", placement)
        feed.updateWindow(MaxNativeFeedWindow(listOf("a")))
        runCurrent()
        val cached = fixture.sources.single().complete(61)
        runCurrent()
        feed.updateWindow(MaxNativeFeedWindow(listOf("b")))
        feed.close()
        controls.setReuseUnshownAds(false)
        assertTrue(cached.closed)
        controls.setReuseUnshownAds(true)
        val pending = controls.session("pending", placement)
        pending.updateWindow(MaxNativeFeedWindow(listOf("p")))
        runCurrent()
        pending.updateWindow(MaxNativeFeedWindow(emptyList()))
        controls.setReuseUnshownAds(false)
        controls.setReuseUnshownAds(true)
        runCurrent()
        assertEquals(0, controls.state.value.loading)
        assertEquals(0, controls.state.value.readyOrMounted)
        controls.closeSession("pending")
    }

    @Test
    fun visibleDemandPreemptsLateReuseAndRevisionCancelsOrphanedWork() = runTest {
        val fixture = fixture()
        val donor = fixture.manager.open(placement)
        donor.updateWindow(MaxNativeFeedWindow(listOf("a")))
        runCurrent()
        donor.updateWindow(MaxNativeFeedWindow(emptyList()))
        val receiver = fixture.manager.open(placement.copy(id = "other"))
        receiver.updateWindow(MaxNativeFeedWindow(listOf("b")))
        runCurrent()
        assertEquals(1, fixture.sources.first().clears)
        assertEquals(2, fixture.sources.size)
        receiver.close()
        fixture.revision.value++
        runCurrent()
        assertEquals(0, fixture.manager.state.value.loading)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
        donor.close()
    }

    @Test
    fun interactionInvalidatesAnUnshownCachedCreativeAndPressureStopsLateHarvest() = runTest {
        val fixture = fixture(maximumAds = 3)
        val session = fixture.manager.open(placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("a")))
        runCurrent()
        val events = NativeLeaseEvents {}
        val ad = fixture.sources.single().complete(66, events)
        runCurrent()
        session.close()
        events.record(MaxAdEvent.Clicked(placement.id, ad.info.ad))
        runCurrent()
        assertTrue(ad.closed)
        val pending = fixture.manager.open(placement)
        pending.updateWindow(MaxNativeFeedWindow(listOf("b")))
        runCurrent()
        pending.close()
        fixture.manager.setMemoryPressure(MaxNativeMemoryPressure.Critical)
        runCurrent()
        assertEquals(0, fixture.manager.state.value.loading)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
    }

    @Test
    fun reuseKeepsTwoPerPlacementAndHasNoThirtySecondGlobalExpiry() = runTest {
        val fixture = fixture(maximumAds = 12)
        val all = mutableListOf<FakeCreative>()
        repeat(3) { group ->
            val feed = fixture.manager.open(placement.copy(id = "placement-$group"))
            feed.updateWindow(MaxNativeFeedWindow(listOf("a", "b", "c")))
            runCurrent()
            val source = fixture.sources.last()
            repeat(3) { index -> all += source.complete((group * 3 + index).toLong()); runCurrent() }
            feed.close()
        }
        assertEquals(6, fixture.manager.state.value.readyOrMounted)
        assertEquals(listOf(true, false, false, true, false, false, true, false, false), all.map { it.closed })
        advanceTimeBy(31.seconds)
        runCurrent()
        assertEquals(6, fixture.manager.state.value.readyOrMounted)
        fixture.manager.clear()
        assertTrue(all.all { it.closed })
    }

    @Test
    fun cachedExpiryUsesRemainingThreeQuarterLifetimeRatherThanRestartingItsAge() = runTest {
        val fixture = fixture(maximumAds = 3)
        val clock = kotlin.time.TestTimeSource()
        val feed = fixture.manager.open(placement)
        feed.updateWindow(MaxNativeFeedWindow(listOf("a")))
        runCurrent()
        val creative = fixture.sources.single().complete(90, lifetime = 100.seconds, loadedAt = clock.markNow())
        runCurrent()
        clock += 74.seconds
        feed.close()
        assertFalse(creative.closed)
        clock += 2.seconds
        advanceTimeBy(2.seconds)
        runCurrent()
        assertTrue(creative.closed)
        assertEquals(0, fixture.manager.state.value.readyOrMounted)
    }

    @Test
    fun defaultInactiveRetentionKeepsOneAnchorUntilThirtyMinuteParking() = runTest {
        val fixture = fixture(maximumAds = 6, reuse = false)
        val session = fixture.manager.session("default-retention", placement)
        session.updateWindow(MaxNativeFeedWindow(listOf("a", "b", "c")))
        runCurrent()
        val creatives = (1L..3L).map { fixture.sources.single().complete(it).also { runCurrent() } }
        session.setActive(false)
        runCurrent()
        assertEquals(1, creatives.count { !it.closed })
        assertEquals(1, fixture.manager.state.value.readyOrMounted)
        advanceTimeBy(29.minutes)
        runCurrent()
        assertEquals(MaxNativeFeedStatus.Inactive, session.status.value)
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(MaxNativeFeedStatus.Parked, session.status.value)
        assertTrue(creatives.all { it.closed })
        assertSame(session, fixture.manager.session("default-retention", placement))
        session.setActive(true)
        runCurrent()
        assertIs<MaxNativeSlotState.Loading>(session.state.value["a"])
        session.close()
    }

    @Test
    fun defaultPoliciesBoundInventoryAndSessions() {
        val limits = MaxNativeFeedLimits()
        assertEquals(64, limits.maxSessions)
        assertEquals(32, limits.maxInactiveSessions)
        assertEquals(3, MaxNativePoolPolicy().capacity)
        assertEquals(1.hours, MaxNativePoolPolicy().lifetime)
    }

    private class Fixture(
        val manager: MaxNativeFeedManager,
        val revision: MutableStateFlow<Long>,
        val permission: MutableStateFlow<Boolean>,
        val sources: List<FakeInventory>,
        val placements: List<MaxPlacement>,
    )

    private class FakeInventory(val emit: (MaxAdEvent) -> Unit) : NativeFeedInventory {
        val results = Channel<Pair<MaxNativeLease?, MaxAdError?>>(Channel.UNLIMITED)
        var requests = 0
        var clears = 0
        override suspend fun load(): Pair<MaxNativeLease?, MaxAdError?> {
            requests++
            return results.receive()
        }
        override suspend fun clear() { clears++ }
        override suspend fun close() { results.close() }
        suspend fun complete(id: Long, events: NativeLeaseEvents? = null, lifetime: kotlin.time.Duration = 3.minutes,
            loadedAt: kotlin.time.TimeMark = kotlin.time.TimeSource.Monotonic.markNow()): FakeCreative {
            val creative = FakeCreative(id)
            results.send(MaxNativeLease(creative, lifetime, 0L, events, loadedAt) to null)
            return creative
        }
    }

    private class FakeCreative(id: Long) : MaxNativeCreative {
        override val info = MaxNativeInfo(MaxAdInfo("unit", null, null, null, null, null, instanceId = id),
            "Title", null, null, null, null, null)
        override val layoutAssets = NativeLayoutAssets(emptySet(), null)
        override val isExpired: Boolean get() = closed || vendorExpired.value
        override val vendorExpired = MutableStateFlow(false)
        var closed = false
        override fun close() { closed = true }
    }

    private companion object {
        val placement = MaxPlacement("native", MaxAdUnitIds("android", "ios"))
    }
}
