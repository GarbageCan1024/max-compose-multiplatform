@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package dev.garbage.max.cmp

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MaxNativePoolRoutingTest {
    @Test fun accountChangeInterruptsBothPendingRequestsAndRetryBackoff() = runTest {
        for (backoff in listOf(false, true)) {
            val runtime = Runtime(StandardTestDispatcher(testScheduler))
            val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), {}, runtime)
            val old = async { pool.preload() }
            runCurrent()
            if (backoff) {
                runtime.complete(MaxAdError(MaxAdErrorKind.Load, "Network error", -1000))
                runCurrent()
            }
            assertFalse(old.isCompleted)
            runtime.inventoryRevision.value++
            val fresh = async { pool.preload() }
            runCurrent()
            assertTrue(old.isCompleted)
            assertEquals(0, old.await())
            assertEquals(2, runtime.requests)
            assertEquals(if (backoff) 0 else 1, runtime.cancels)
            runtime.complete(null)
            assertEquals(1, fresh.await())
            assertIs<MaxAdEvent.Loaded>(runtime.events.single())
            pool.close()
        }
    }

    @Test fun telemetryCannotStartANativeRequestAfterSwitchingAccounts() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        runtime.resolveUnit = { runtime.inventoryRevision.value++; "unit" }
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), {}, runtime)
        val task = async { pool.preload() }
        runCurrent()
        assertTrue(task.isCompleted)
        assertEquals(0, task.await())
        assertEquals(0, runtime.requests)
        assertEquals(MaxLoadResult.Discarded, runtime.outcomes.single())
        pool.close()
    }

    @Test fun clearingFullScreenInventoryCannotSynchronouslyExposeOldNativeAds() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val platform = MaxEngineTest.FakePlatform()
        val engine = MaxEngine({ platform }, dispatcher)
        val init = async { engine.initialize(MaxEngineTest.config) }
        runCurrent()
        platform.ready()
        init.await()
        val runtime = Runtime(dispatcher)
        val bridge = object : NativePoolRuntime by runtime {
            override val inventoryRevision = engine.inventoryRevision
            override val revision get() = inventoryRevision.value
            override val allowed get() = nativeInventoryAllowed(engine.canRequestAds, engine.inventoryChanging)
        }
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), {}, bridge)
        val offer = async { pool.preload() }
        runCurrent()
        runtime.complete(null)
        assertEquals(1, offer.await())
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val load = async { ad.load() }
        runCurrent()
        platform.drivers.single().loaded()
        load.await()
        val taken = engine.scope.async(start = CoroutineStart.UNDISPATCHED) {
            ad.state.first { it == MaxLoadState.Idle }
            pool.take()
        }
        engine.scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.updatePublisherId("next") }
        runCurrent()
        assertTrue(taken.isCompleted)
        assertNull(taken.await())
        assertEquals(1, runtime.released)
        pool.close()
        ad.close()
    }

    @Test fun queuedOnAnotherDispatcherBeforeClearOrIdentityChangeCannotRequestFreshAds() = runTest {
        val caller = StandardTestDispatcher(testScheduler)
        for (clear in listOf(true, false)) {
            val runtime = Runtime(StandardTestDispatcher(testScheduler))
            val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), {}, runtime)
            withContext(runtime.dispatcher) {
                val pending = async(caller, start = CoroutineStart.UNDISPATCHED) { pool.preload() }
                if (clear) pool.clear() else runtime.inventoryRevision.value++
                assertEquals(0, pending.await())
            }
            assertEquals(0, runtime.requests)
            pool.close()
        }
    }

    @Test fun cancelledOwnerCanCloseATakenLeaseAndDrainThePoolInOneFinallyBlock() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        Dispatchers.setMain(runtime.dispatcher)
        try {
            val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 2), {}, runtime)
            val load = async { pool.preload() }
            repeat(2) { runCurrent(); runtime.complete(null) }
            assertEquals(2, load.await())
            val lease = checkNotNull(pool.take())
            val owner = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally {
                    lease.close()
                    pool.clear()
                    pool.close()
                }
            }
            owner.cancelAndJoin()
            assertEquals(2, runtime.released)
            assertEquals(0, pool.readyCount.value)
            assertEquals(0, pool.preload())
            assertEquals(2, runtime.requests)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(MaxPlatformViewApi::class)
    @Test fun vendorExpiryWakesThePoolViewAfterItTakesTheCreative() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 2), {}, runtime)
        val load = async { pool.preload() }
        runCurrent()
        runtime.complete(null)
        val firstExpired = runtime.vendorExpired
        runCurrent()
        runtime.complete(null)
        assertEquals(2, load.await())
        val lease = checkNotNull(pool.take())
        val waiter = async { lease.awaitVendorExpiration() }
        runCurrent()
        assertFalse(waiter.isCompleted)
        firstExpired.value = true
        runCurrent()
        assertTrue(waiter.isCompleted)
        assertFalse(lease.isCurrent(0))
        lease.destroy()
        val fresh = checkNotNull(pool.take())
        assertTrue(fresh.isCurrent(0))
        assertEquals(1, runtime.released)
        fresh.destroy()
        pool.close()
    }

    @Test fun staleNativeSuccessIsDiscardedBeforeBusinessOrGlobalDelivery() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val events = mutableListOf<MaxAdEvent>()
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), events::add, runtime)
        val old = async { pool.preload() }
        val queued = async { pool.preload() }
        runCurrent()
        runtime.inventoryRevision.value++
        runtime.complete(null)
        assertEquals(0, old.await())
        assertEquals(0, queued.await())
        assertEquals(1, runtime.requests)
        assertTrue(events.isEmpty())
        assertTrue(runtime.events.isEmpty())
        assertEquals(MaxLoadResult.Discarded, runtime.outcomes.single())
        assertEquals(1, runtime.released)
        assertNull(pool.take())

        val fresh = async { pool.preload() }
        runCurrent()
        runtime.complete(null)
        assertEquals(1, fresh.await())
        assertIs<MaxAdEvent.Loaded>(events.single())
        assertEquals(events, runtime.events)
        assertEquals(1, pool.readyCount.value)
        pool.close()
    }

    @Test fun vendorExpiryBeforeHandoffNeverReportsALoadedCreative() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val events = mutableListOf<MaxAdEvent>()
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), events::add, runtime)
        val preload = async { pool.preload() }
        runCurrent()
        runtime.complete(null)
        runtime.vendorExpired.value = true
        assertEquals(0, preload.await())
        assertTrue(events.isEmpty())
        assertTrue(runtime.events.isEmpty())
        assertEquals(MaxLoadResult.Discarded, runtime.outcomes.single())
        assertEquals(1, runtime.released)
        pool.close()
    }

    @Test fun idleCacheDropsStaleExpiredAndVendorInvalidatedCreativesWithoutAnotherTake() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, lifetime = 30.seconds), {}, runtime)
        repeat(3) { index ->
            val preload = async { pool.preload() }
            runCurrent()
            runtime.complete(null)
            assertEquals(1, preload.await())
            assertEquals(1, pool.readyCount.value)
            when (index) {
                0 -> runtime.inventoryRevision.value++
                1 -> runtime.vendorExpired.value = true
                else -> advanceTimeBy(30.seconds)
            }
            runCurrent()
            assertEquals(0, pool.readyCount.value)
            assertEquals(index + 1, runtime.released)
        }
        pool.close()
    }

    @Test fun cacheExpiryStopsOwningACreativeOnceTaken() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, lifetime = 30.seconds), {}, runtime)
        val request = async { pool.preload() }
        runCurrent()
        runtime.complete(null)
        request.await()
        val lease = checkNotNull(pool.take())
        runtime.inventoryRevision.value++
        advanceTimeBy(31.seconds)
        pool.close()
        assertEquals(0, runtime.released)
        lease.destroy()
        assertEquals(1, runtime.released)
    }

    @Test fun clearAndCloseEndBackoffWithoutBlockingNewDemand() = runTest {
        for (close in listOf(false, true)) {
            val runtime = Runtime(StandardTestDispatcher(testScheduler))
            val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, retryDelay = 20.seconds), {}, runtime)
            val first = async { pool.preload() }
            val queued = async { pool.preload() }
            runCurrent()
            runtime.complete(MaxAdError(MaxAdErrorKind.Load, "network", -1000))
            runCurrent()
            if (close) pool.close() else pool.clear()
            val fresh = async { pool.preload() }
            runCurrent()
            assertTrue(first.isCompleted)
            assertTrue(queued.isCompleted)
            assertEquals(0, first.await())
            assertEquals(0, queued.await())
            assertEquals(if (close) 1 else 2, runtime.requests)
            if (!close) runtime.complete(null)
            assertEquals(if (close) 0 else 1, fresh.await())
            if (close) assertTrue(runtime.events.isEmpty()) else assertIs<MaxAdEvent.Loaded>(runtime.events.single())
            pool.close()
        }
    }

    @Test fun capacityAboveTenLoadsAndReleasesEveryCreative() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 12), {}, runtime)
        val load = async { pool.preload() }
        repeat(12) { runCurrent(); runtime.complete(null) }
        assertEquals(12, load.await())
        assertEquals(12, pool.readyCount.value)
        pool.clear()
        assertEquals(0, pool.readyCount.value)
        assertEquals(12, runtime.released)
        assertFailsWith<IllegalArgumentException> { MaxNativePoolPolicy(capacity = 0) }
        assertFailsWith<IllegalArgumentException> { pool.preload(13) }
        pool.close()
    }

    @Test fun callerCancellationDuringBackoffReleasesQueuedDemandWithoutBusinessFailure() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, retryDelay = 20.seconds), {}, runtime)
        val first = async { pool.preload() }
        val queued = async { pool.preload() }
        runCurrent()
        runtime.complete(MaxAdError(MaxAdErrorKind.Load, "network", -1000))
        runCurrent()
        first.cancel()
        runCurrent()
        assertTrue(first.isCancelled)
        assertEquals(2, runtime.requests)
        runtime.complete(null)
        assertEquals(1, queued.await())
        assertIs<MaxAdEvent.Loaded>(runtime.events.single())
        pool.close()
    }
    @Test fun abandonedTimeoutRemainsGlobalWithoutNotifyingTheFormerOwnerOrRetrying() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val owner = mutableListOf<MaxAdEvent>()
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, requestTimeout = 100.milliseconds,
            attempts = 3, retryDelay = 1.milliseconds), owner::add, runtime)
        val request = async { pool.preload() }
        runCurrent()
        pool.stopRetrying()
        advanceUntilIdle()
        assertEquals(0, request.await())
        assertTrue(owner.isEmpty())
        assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxAdEvent.LoadFailed>(runtime.events.single()).error.kind)
        assertEquals(listOf<MaxLoadResult>(MaxLoadResult.TimedOut), runtime.outcomes)
        assertEquals(1, runtime.requests)
        assertEquals(1, runtime.cancels)
        pool.close()
    }

    @Test fun currentOwnerStillReceivesTimeoutAndSynchronousFailure() = runTest {
        for (throwOnRequest in listOf(false, true)) {
            val runtime = Runtime(StandardTestDispatcher(testScheduler)).apply { fail = throwOnRequest }
            val owner = mutableListOf<MaxAdEvent>()
            val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, requestTimeout = 100.milliseconds, attempts = 1), owner::add, runtime)
            val request = async { pool.preload() }
            advanceUntilIdle()
            assertEquals(0, request.await())
            val failure = assertIs<MaxAdEvent.LoadFailed>(owner.single())
            assertEquals(if (throwOnRequest) MaxAdErrorKind.Load else MaxAdErrorKind.Timeout, failure.error.kind)
            assertEquals(owner, runtime.events)
            pool.close()
        }
    }

    @Test fun missingPlatformIdReportsConfigurationWithoutRequestOrRetry() = runTest {
        for (resolve in listOf(MaxAdUnitIds::requireAndroid, MaxAdUnitIds::requireIos)) {
            val runtime = Runtime(StandardTestDispatcher(testScheduler)).apply { resolveUnit = resolve }
            val events = mutableListOf<MaxAdEvent>()
            val pool = MaxNativePool(placement.copy(adUnitIds = MaxAdUnitIds()),
                MaxNativePoolPolicy(attempts = 3), events::add, runtime)
            assertEquals(0, pool.preload())
            assertEquals(1, runtime.starts)
            assertEquals(0, runtime.requests)
            assertEquals(MaxAdErrorKind.Configuration, assertIs<MaxAdEvent.LoadFailed>(events.single()).error.kind)
            assertEquals(events, runtime.events)
            pool.close()
        }
    }

    @Test fun transientFailuresRetryWithOneDeadlineAndOneFinalBusinessEvent() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val events = mutableListOf<MaxAdEvent>()
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, attempts = 3), events::add, runtime)
        val load = async { pool.preload() }
        runCurrent()
        runtime.complete(MaxAdError(MaxAdErrorKind.Load, "network", -1000))
        runCurrent()
        assertTrue(events.isEmpty())
        advanceTimeBy(1999)
        runCurrent()
        assertEquals(1, runtime.requests)
        advanceTimeBy(1)
        runCurrent()
        runtime.complete(MaxAdError(MaxAdErrorKind.Load, "network", -1000))
        runCurrent()
        advanceTimeBy(3999)
        runCurrent()
        assertEquals(2, runtime.requests)
        advanceTimeBy(1)
        runCurrent()
        runtime.complete(null)
        assertEquals(1, load.await())
        assertTrue(events.none { it is MaxAdEvent.LoadFailed })
        assertEquals(3, runtime.outcomes.size)
        pool.close()
    }

    @Test fun noFillStopsAndDeadlineIncludesBackoffAndInFlightRetry() = runTest {
        for ((code, budget, expectedRequests) in listOf(Triple(204L, 30.seconds, 1), Triple(-1000L, 1.seconds, 1), Triple(-1000L, 3.seconds, 2))) {
            val runtime = Runtime(StandardTestDispatcher(testScheduler))
            val events = mutableListOf<MaxAdEvent>()
            val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1, attempts = 4, requestTimeout = budget), events::add, runtime)
            val load = async { pool.preload() }
            runCurrent()
            runtime.complete(MaxAdError(MaxAdErrorKind.Load, "failed", code))
            advanceUntilIdle()
            assertEquals(0, load.await())
            assertEquals(expectedRequests, runtime.requests)
            val error = assertIs<MaxAdEvent.LoadFailed>(events.single()).error
            assertEquals(if (code == 204L) MaxAdErrorKind.Load else MaxAdErrorKind.Timeout, error.kind)
            assertEquals(runtime.starts, runtime.outcomes.size)
            pool.close()
        }
    }

    @Test fun clearInvalidatesAQueuedNativePreload() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), {}, runtime)
        val first = async { pool.preload() }
        val queued = async { pool.preload() }
        runCurrent()
        pool.clear()
        runCurrent()
        assertEquals(0, first.await())
        assertEquals(0, queued.await())
        assertEquals(1, runtime.requests)
        assertEquals(1, runtime.cancels)
        pool.close()
    }

    @Test fun callerTimeoutIsCancellationRatherThanTheNativeSequenceDeadline() = runTest {
        val runtime = Runtime(StandardTestDispatcher(testScheduler))
        val events = mutableListOf<MaxAdEvent>()
        val pool = MaxNativePool(placement, MaxNativePoolPolicy(capacity = 1), events::add, runtime)
        val caller = async { kotlinx.coroutines.withTimeoutOrNull(100.milliseconds) { pool.preload() } }
        advanceUntilIdle()
        assertNull(caller.await())
        assertEquals(listOf<MaxLoadResult>(MaxLoadResult.Cancelled), runtime.outcomes)
        assertEquals(1, runtime.cancels)
        assertTrue(events.isEmpty())
        pool.close()
    }

    private class Runtime(override val dispatcher: kotlinx.coroutines.CoroutineDispatcher) : NativePoolRuntime {
        override val allowed = true
        override val inventoryRevision = MutableStateFlow(0L)
        var vendorExpired = MutableStateFlow(false)
        var fail = false
        private lateinit var respond: (MaxAdError?) -> Unit
        fun complete(error: MaxAdError?) = respond(error)
        var requests = 0
        var starts = 0
        var resolveUnit: ((MaxAdUnitIds) -> String)? = null
        var cancels = 0
        var released = 0
        val events = mutableListOf<MaxAdEvent>()
        val outcomes = mutableListOf<MaxLoadResult>()
        override fun request(placement: MaxPlacement, onEvent: (MaxAdEvent) -> Unit, onResult: (MaxNativeCreative?) -> Unit): () -> Unit {
            requests++
            if (fail) error("Unavailable")
            respond = { error ->
                if (error != null) {
                    onEvent(MaxAdEvent.LoadFailed(placement.id, error))
                    onResult(null)
                } else {
                    val expired = MutableStateFlow(false)
                    vendorExpired = expired
                    val creative = object : MaxNativeCreative {
                        override val info = MaxNativeInfo(MaxAdInfo("unit", null, null, null, null, null), "Title", null, null, null, null, null)
                        override val layoutAssets = dev.garbage.max.cmp.nativead.NativeLayoutAssets(emptySet(), null)
                        override val vendorExpired = expired
                        override val isExpired: Boolean get() = expired.value
                        override fun close() { released++ }
                    }
                    onEvent(MaxAdEvent.Loaded(placement.id, creative.info.ad))
                    onResult(creative)
                }
            }
            return { cancels++ }
        }
        override fun start(placement: MaxPlacement, attempt: Int, origin: MaxLoadOrigin, tag: String?): MaxLoadTrace? {
            starts++
            resolveUnit?.let { assertTrue(it(placement.adUnitIds).isNotBlank()) }
            return null
        }
        override fun finish(trace: MaxLoadTrace?, outcome: MaxLoadResult, ad: MaxAdInfo?) { outcomes += outcome }
        override fun measure(measurement: MaxLoadMeasurement) = Unit
        override fun event(event: MaxAdEvent) { events += event }
        override fun expire(placementId: String) = Unit
    }
    private val placement = MaxPlacement("native", MaxAdUnitIds("android", "ios"))
}
