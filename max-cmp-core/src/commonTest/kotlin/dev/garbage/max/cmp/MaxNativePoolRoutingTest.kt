@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package dev.garbage.max.cmp

import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MaxNativePoolRoutingTest {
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
            assertTrue(runtime.events.isEmpty())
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
        assertTrue(runtime.events.isEmpty())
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
        override val revision = 0L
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
                    onResult(object : MaxNativeCreative {
                        override val info = MaxNativeInfo(MaxAdInfo("unit", null, null, null, null, null), "Title", null, null, null, null, null)
                        override val layoutAssets = dev.garbage.max.cmp.nativead.NativeLayoutAssets(emptySet(), null)
                        override val isExpired = false
                        override fun close() { released++ }
                    })
                }
            }
            return { cancels++ }
        }
        override fun start(placement: MaxPlacement, attempt: Int, origin: MaxLoadOrigin, tag: String?): MaxLoadTrace? {
            starts++
            resolveUnit?.invoke(placement.adUnitIds)
            return null
        }
        override fun finish(trace: MaxLoadTrace?, outcome: MaxLoadResult, ad: MaxAdInfo?) { outcomes += outcome }
        override fun measure(measurement: MaxLoadMeasurement) = Unit
        override fun event(event: MaxAdEvent) { events += event }
        override fun expire(placementId: String) = Unit
    }
    private val placement = MaxPlacement("native", MaxAdUnitIds("android", "ios"))
}
