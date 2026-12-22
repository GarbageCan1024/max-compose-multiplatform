@file:OptIn(MaxPlatformViewApi::class)

package dev.garbage.max.cmp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MaxBannerControllerTest {
    @Test fun staleLoadCannotWinBeforeTheRevisionCollectorRuns() = runTest {
        val revision = MutableStateFlow(0L)
        val events = mutableListOf<MaxAdEvent>()
        val drivers = mutableListOf<FakeBanner>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = events::add, dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true), inventoryRevision = revision, scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds(android = "unit")), MaxBannerConfiguration())
        val waiter = async { controller.load() }
        runCurrent()
        revision.value++
        drivers.single().loaded("stale")
        runCurrent()
        assertTrue(events.none { it is MaxAdEvent.Loaded })
        assertEquals(MaxLoadState.Closed, waiter.await())
        assertTrue(drivers.single().closed)
        assertEquals(null, controller.views.value)
    }

    @Test fun accountChangeBlocksRequestsBeforeRevisionPublication() = runTest {
        var changing = false
        val drivers = mutableListOf<FakeBanner>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = {}, dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
            inventoryChanging = { changing },
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds(android = "unit")), MaxBannerConfiguration())
        changing = true
        assertEquals(MaxLoadState.Closed, controller.load())
        assertEquals(MaxLoadState.Closed, controller.refresh())
        assertEquals(0, drivers.single().requests)
        assertTrue(drivers.single().closed)
    }

    @Test fun aVisiblePulseNeverStartsAQueuedRefreshAfterHiding() = runTest {
        val sequence = mutableListOf<String>()
        val main = StandardTestDispatcher(testScheduler)
        val controller = MaxBannerController(
            create = { placement, _, event ->
                val driver = FakeBanner(placement.id, event)
                object : MaxBannerHandle<Any> by driver {
                    override fun preload(): Boolean {
                        sequence.add("load")
                        return driver.preload()
                    }
                }
            },
            onEvent = {}, dispatcher = main, permission = MutableStateFlow(true),
            inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds(android = "unit")),
            MaxBannerConfiguration(refresh = MaxBannerRefresh.Manual))
        controller.enqueueRefresh()
        runCurrent()
        launch(main) {
            sequence.add("show")
            controller.setVisible(true)
            yield()
            sequence.add("hide")
            controller.setVisible(false)
            sequence.add("hidden")
        }
        runCurrent()
        assertFalse(sequence.indexOf("load") > sequence.indexOf("hide"), sequence.toString())
        controller.setVisible(true)
        runCurrent()
        assertEquals(1, sequence.count { it == "load" })
        controller.close()
    }

    @Test fun uiRefreshWaitsUntilTheNativeWindowIsVisibleAgain() = runTest {
        lateinit var windowChanged: (Boolean) -> Unit
        lateinit var driver: FakeBanner
        val controller = MaxBannerController(
            create = { placement, _, event ->
                driver = FakeBanner(placement.id, event)
                object : MaxBannerHandle<Any> by driver {
                    override fun observeWindow(onChange: (Boolean) -> Unit) {
                        windowChanged = onChange
                        onChange(false)
                    }
                }
            },
            onEvent = {}, dispatcher = StandardTestDispatcher(testScheduler), permission = MutableStateFlow(true),
            inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds(android = "unit")), MaxBannerConfiguration())
        controller.setVisible(true)
        controller.enqueueRefresh()
        runCurrent()
        assertEquals(0, driver.requests)
        windowChanged(true)
        runCurrent()
        assertEquals(1, driver.requests)
        windowChanged(false)
        controller.enqueueRefresh()
        driver.loaded()
        runCurrent()
        assertEquals(1, driver.requests)
        windowChanged(true)
        runCurrent()
        assertEquals(2, driver.requests)
        controller.close()
    }

    @Test fun cancelledOwnerCanCloseTheControllerFromFinally() = runTest {
        val (controller, drivers) = fixture()
        val owner = launch {
            try {
                awaitCancellation()
            } finally {
                controller.close()
            }
        }
        runCurrent()
        owner.cancelAndJoin()
        assertTrue(drivers.single().closed)
        assertEquals(MaxLoadState.Closed, controller.state.value)
    }

    @Test fun cancelledControllerHandoffReleasesEveryAllocatedView() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(main)
        try {
            val instances = MaxBannerInstances()
            repeat(17) {
                var released = false
                val handoff = async(start = CoroutineStart.UNDISPATCHED) {
                    createBannerController(MaxPlacement("slot", MaxAdUnitIds("android", "ios")), MaxBannerConfiguration(), {}) {
                        placement, _, callback ->
                        instances.checkCapacity(placement.id)
                        instances.register(placement.id)
                        val banner = FakeBanner(placement.id, callback)
                        object : MaxBannerHandle<Any> by banner {
                            override fun close() {
                                instances.retire(placement.id) { banner.close(); released = true }
                            }
                        }
                    }
                }
                // The controller has bound its view, but has not returned to the caller yet.
                launch(main) { handoff.cancel() }
                runCurrent()
                assertTrue(handoff.isCancelled)
                assertTrue(released)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun offscreenTimeoutRecreatesViewOnViewportReentryAndDrainsOneRefresh() = runTest {
        val (controller, drivers) = fixture()
        controller.setVisible(true)
        drivers.single().automaticRequest()
        controller.setVisible(false)
        controller.enqueueRefresh()
        advanceTimeBy(101.milliseconds)
        runCurrent()
        assertTrue(drivers.single().closed)
        assertEquals(null, controller.views.value)
        controller.setVisible(true)
        runCurrent()
        assertEquals(2, drivers.size)
        assertEquals(drivers.last().view, controller.views.value)
        assertEquals(1, drivers.last().requests)
        drivers.last().loaded()
        runCurrent()
        assertIs<MaxLoadState.Ready>(controller.state.value)
        controller.close()
    }

    @Test fun rejectedRefreshCannotPoisonFutureUiOrExplicitRequests() = runTest {
        val permission = MutableStateFlow(false)
        val drivers = mutableListOf<FakeBanner>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = {}, dispatcher = StandardTestDispatcher(testScheduler),
            permission = permission, inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds("android", "ios")), MaxBannerConfiguration())
        assertEquals(MaxAdErrorKind.Consent, assertIs<MaxLoadState.Failed>(controller.refresh()).error.kind)
        permission.value = true
        controller.enqueueRefresh()
        runCurrent()
        val driver = drivers.single()
        assertEquals(0, driver.requests)
        controller.setVisible(true)
        runCurrent()
        assertEquals(1, driver.requests)
        driver.loaded()
        runCurrent()
        val manual = async { controller.refresh() }
        runCurrent()
        assertEquals(2, driver.requests)
        driver.loaded()
        assertIs<MaxLoadState.Ready>(manual.await())
        controller.close()
    }

    @Test
    fun missingPlatformIdIsConfigurationFailureAndReconfigurationRecovers() = runTest {
        for (resolve in listOf(MaxAdUnitIds::requireAndroid, MaxAdUnitIds::requireIos)) {
            val drivers = mutableListOf<FakeBanner>()
            val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
            val controller = MaxBannerController(
                create = { selected, _, event ->
                    assertTrue(resolve(selected.adUnitIds).isNotBlank())
                    FakeBanner(selected.id, event).also(drivers::add)
                },
                onEvent = {}, dispatcher = StandardTestDispatcher(testScheduler),
                permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L), scope = scope,
            )
            val invalid = MaxPlacement("banner", MaxAdUnitIds())
            controller.bind(invalid, MaxBannerConfiguration())
            fun assertConfiguration() {
                val error = assertIs<MaxLoadState.Failed>(controller.state.value).error
                assertEquals(MaxAdErrorKind.Configuration, error.kind)
                assertTrue(error.message.contains("MaxAdUnitIds("))
                assertTrue(drivers.isEmpty())
            }
            assertConfiguration()
            controller.setVisible(true)
            assertConfiguration()
            assertEquals(MaxAdErrorKind.Configuration, assertIs<MaxLoadState.Failed>(controller.load()).error.kind)
            val fixed = async { controller.load(invalid.copy(adUnitIds = MaxAdUnitIds("android", "ios")), MaxBannerConfiguration()) }
            runCurrent()
            drivers.single().loaded()
            assertIs<MaxLoadState.Ready>(fixed.await())
            controller.close()
        }
    }

    @Test
    fun reconfigurationReplacesTheViewAndDoesNotCompleteWithAnOldCallback() = runTest {
        val drivers = mutableListOf<FakeBanner>()
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = {},
            dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true),
            inventoryRevision = MutableStateFlow(0L),
            scope = scope,
        )
        val placement = MaxPlacement("banner", MaxAdUnitIds("android", "ios"))
        controller.bind(placement, MaxBannerConfiguration())
        val first = async { controller.load() }
        runCurrent()
        assertEquals(1, drivers[0].requests)
        val second = async { controller.load(placement, MaxBannerConfiguration(MaxBannerSize.MediumRectangle)) }
        runCurrent()
        assertTrue(drivers[0].closed)
        assertEquals(2, drivers.size)
        assertEquals(drivers[1].view, controller.views.value)
        assertIs<MaxLoadState.Failed>(first.await())
        drivers[0].loaded()
        runCurrent()
        assertFalse(second.isCompleted)
        drivers[1].loaded()
        assertIs<MaxLoadState.Ready>(second.await())
        controller.close()
    }

    @Test
    fun refreshWaitsForAutoRequestThenReturnsTheNewManualResult() = runTest {
        val drivers = mutableListOf<FakeBanner>()
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = {},
            dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true),
            inventoryRevision = MutableStateFlow(0L),
            scope = scope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds("android", "ios")), MaxBannerConfiguration())
        val driver = drivers.single()
        driver.busy = true
        val refresh = async { controller.refresh() }
        runCurrent()
        assertEquals(0, driver.requests)
        driver.loaded("automatic")
        runCurrent()
        assertFalse(refresh.isCompleted)
        assertEquals(1, driver.requests)
        driver.loaded("manual")
        assertEquals("manual", assertIs<MaxLoadState.Ready>(refresh.await()).ad.adUnitId)
        controller.close()
    }

    @Test
    fun nativeWatchdogReplacesAnUnresponsiveAutoRefreshAndIgnoresItsLateCallback() = runTest {
        val drivers = mutableListOf<FakeBanner>()
        val events = mutableListOf<MaxAdEvent>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = events::add,
            dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true),
            inventoryRevision = MutableStateFlow(0L),
            scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds("android", "ios")),
            MaxBannerConfiguration(loadTimeout = 100.milliseconds))
        val original = drivers.single()
        original.automaticRequest()
        val shortWaiter = async { controller.load(20.milliseconds) }
        runCurrent()
        advanceTimeBy(20.milliseconds)
        assertIs<MaxLoadState.Failed>(shortWaiter.await())
        assertIs<MaxLoadState.Loading>(controller.state.value)
        advanceTimeBy(80.milliseconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxLoadState.Failed>(controller.state.value).error.kind)
        assertTrue(original.closed)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.LoadFailed>().size)

        val refresh = async { controller.refresh() }
        runCurrent()
        val replacement = drivers.last()
        assertEquals(2, drivers.size)
        assertEquals(1, replacement.requests)
        original.loaded("stale")
        runCurrent()
        assertFalse(refresh.isCompleted)
        replacement.loaded("replacement")
        assertEquals("replacement", assertIs<MaxLoadState.Ready>(refresh.await()).ad.adUnitId)
        controller.close()
    }

    @Test
    fun nativeInstancesDeferDisposalUntilTheLastOwnerCloses() {
        val instances = MaxBannerInstances()
        val disposed = mutableListOf<Int>()
        instances.register("same-unit")
        instances.register("same-unit")
        instances.retire("same-unit") { disposed += 1 }
        assertTrue(disposed.isEmpty())
        instances.register("other-unit")
        instances.retire("other-unit") { disposed += 2 }
        assertEquals(listOf(2), disposed)
        instances.retire("same-unit") { disposed += 3 }
        assertEquals(listOf(2, 1, 3), disposed)
    }

    @Test
    fun queuedManualRefreshSurvivesCallerTimeoutAndAutoWatchdog() = runTest {
        val (controller, drivers) = fixture()
        val original = drivers.single()
        original.automaticRequest()
        val refresh = async { controller.refresh(20.milliseconds) }
        runCurrent()
        advanceTimeBy(20.milliseconds)
        assertIs<MaxLoadState.Failed>(refresh.await())
        advanceTimeBy(80.milliseconds)
        runCurrent()
        assertTrue(original.closed)
        assertEquals(2, drivers.size)
        assertEquals(1, drivers.last().requests)
        original.loaded("stale")
        drivers.last().loaded("manual")
        assertEquals("manual", assertIs<MaxLoadState.Ready>(controller.state.value).ad.adUnitId)
        controller.close()
    }

    @Test
    fun queuedUiRefreshWaitsForVisibilityAndIsCancelledByClose() = runTest {
        val (controller, drivers) = fixture()
        controller.enqueueRefresh()
        runCurrent()
        assertEquals(0, drivers.single().requests)
        controller.setVisible(true)
        runCurrent()
        assertEquals(1, drivers.single().requests)
        controller.setVisible(false)
        controller.enqueueRefresh()
        drivers.single().loaded()
        runCurrent()
        assertEquals(1, drivers.single().requests)
        controller.close()
        controller.setVisible(true)
        runCurrent()
        assertEquals(1, drivers.single().requests)
    }

    @Test
    fun refreshReceivedDuringAManualRequestStartsAfterItEvenIfWaiterCancels() = runTest {
        val (controller, drivers) = fixture()
        val first = async { controller.refresh() }
        runCurrent()
        val next = async { controller.refresh() }
        runCurrent()
        next.cancel()
        drivers.single().loaded("first")
        runCurrent()
        assertIs<MaxLoadState.Ready>(first.await())
        assertEquals(2, drivers.single().requests)
        drivers.single().loaded("second")
        assertEquals("second", assertIs<MaxLoadState.Ready>(controller.state.value).ad.adUnitId)
        controller.close()
    }

    @Test
    fun manualRefreshKeepsCurrentCreativeOnFailureAndReusesTwoViews() = runTest {
        val (controller, drivers) = fixture(manual = true)
        val load = async { controller.load() }
        runCurrent()
        drivers.single().loaded("original")
        load.await()
        val originalView = controller.view
        val failed = async { controller.refresh() }
        runCurrent()
        assertEquals(originalView, controller.view)
        drivers.last().fail()
        assertIs<MaxLoadState.Failed>(failed.await())
        assertEquals("original", assertIs<MaxLoadState.Ready>(controller.state.value).ad.adUnitId)
        repeat(20) { index ->
            val refresh = async { controller.refresh() }
            runCurrent()
            drivers.single { it.busy }.loaded("manual-$index")
            assertEquals("manual-$index", assertIs<MaxLoadState.Ready>(refresh.await()).ad.adUnitId)
        }
        assertEquals(2, drivers.size)
        assertTrue(drivers.none { it.closed })
        controller.close()
        assertTrue(drivers.all { it.closed })
    }

    @Test
    fun immediateWaiterNeverRestartsTheTimedOutNativeView() = runTest {
        val (controller, drivers) = fixture(immediate = true)
        val original = drivers.single()
        original.automaticRequest()
        val refresh = async { controller.refresh() }
        runCurrent()
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertTrue(original.closed)
        assertEquals(0, original.requests)
        assertEquals(1, drivers.last().requests)
        drivers.last().loaded()
        assertIs<MaxLoadState.Ready>(refresh.await())
        controller.close()
    }

    @Test
    fun retiredSiblingViewsHaveABoundedBudgetAndReleaseItOnFinalClose() {
        val instances = MaxBannerInstances()
        instances.register("unit")
        repeat(15) {
            instances.register("unit")
            instances.retire("unit") {}
        }
        kotlin.test.assertFailsWith<IllegalStateException> { instances.checkCapacity("unit") }
        instances.retire("unit") {}
        instances.register("unit")
        instances.retire("unit") {}
    }

    @Test
    fun visibleBannerRecreatesItsViewAfterWatchdogWithoutAnotherRefreshSignal() = runTest {
        val (controller, drivers) = fixture()
        controller.setVisible(true)
        drivers.single().automaticRequest()
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(2, drivers.size)
        assertTrue(drivers.first().closed)
        assertEquals(drivers.last().view, controller.views.value)
        controller.close()
    }

    @Test
    fun explicitPreloadRefreshCanPromoteAHiddenUiIntent() = runTest {
        val (controller, drivers) = fixture()
        controller.enqueueRefresh()
        runCurrent()
        val refresh = async { controller.refresh() }
        runCurrent()
        assertEquals(1, drivers.single().requests)
        drivers.single().loaded()
        assertIs<MaxLoadState.Ready>(refresh.await())
        controller.close()
    }

    @Test
    fun aFailedReplacementFactoryCanRetryAndDoesNotStrandLoadWaiters() = runTest {
        var fail = false
        val drivers = mutableListOf<FakeBanner>()
        val controller = MaxBannerController(
            create = { placement, _, event ->
                check(!fail)
                FakeBanner(placement.id, event).also(drivers::add)
            },
            onEvent = {}, dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
        )
        val placement = MaxPlacement("banner", MaxAdUnitIds("android", "ios"))
        controller.bind(placement, MaxBannerConfiguration())
        val first = async { controller.load() }
        runCurrent()
        fail = true
        val replacement = controller.load(placement, MaxBannerConfiguration(MaxBannerSize.MediumRectangle))
        assertIs<MaxLoadState.Failed>(replacement)
        assertIs<MaxLoadState.Failed>(first.await())
        fail = false
        val retry = async { controller.load() }
        runCurrent()
        drivers.last().loaded()
        assertIs<MaxLoadState.Ready>(retry.await())
        controller.close()
    }

    @Test fun hiddenUiIntentMustWaitAfterASecondAutomaticRequest() = runTest {
        val handles = mutableListOf<FakeBanner>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(handles::add) },
            onEvent = {}, dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds("android", "ios")), MaxBannerConfiguration())
        controller.setVisible(true)
        val driver = handles.single()
        try {
            driver.automaticRequest()
            controller.enqueueRefresh()
            runCurrent()
            driver.loaded()
            driver.automaticRequest()
            runCurrent()
            controller.setVisible(false)
            driver.loaded()
            runCurrent()
            assertEquals(0, driver.requests, "UI-only refresh must remain queued while hidden")
            controller.setVisible(true)
            runCurrent()
            assertEquals(1, driver.requests)
        } finally { controller.close() }
    }

    private fun TestScope.fixture(manual: Boolean = false, immediate: Boolean = false): Pair<MaxBannerController<Any>, MutableList<FakeBanner>> {
        val drivers = mutableListOf<FakeBanner>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = {}, dispatcher = if (immediate) UnconfinedTestDispatcher(testScheduler) else StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L), scope = backgroundScope,
        )
        controller.bind(MaxPlacement("banner", MaxAdUnitIds("android", "ios")),
            MaxBannerConfiguration(refresh = if (manual) MaxBannerRefresh.Manual else MaxBannerRefresh.Automatic, loadTimeout = 100.milliseconds))
        return controller to drivers
    }

    @Test fun bannerRetriesOnlyTransientFailuresAndEmitsOnlyTheFinalOutcome() = runTest {
        val drivers = mutableListOf<FakeBanner>()
        val events = mutableListOf<MaxAdEvent>()
        val global = mutableListOf<MaxAdEvent>()
        val controller = MaxBannerController(
            create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
            onEvent = events::add, dispatcher = StandardTestDispatcher(testScheduler),
            permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L), scope = backgroundScope, globalEvent = global::add)
        controller.bind(MaxPlacement("banner", MaxAdUnitIds(android = "android")), MaxBannerConfiguration(attempts = 3))
        val load = async { controller.load() }
        runCurrent()
        val driver = drivers.single()
        driver.fail(-1000)
        runCurrent()
        assertTrue(events.isEmpty())
        assertTrue(driver.retryPending)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(2, driver.requests)
        assertEquals(2, driver.attempt)
        driver.fail(-1000)
        advanceTimeBy(4.seconds)
        runCurrent()
        assertEquals(3, driver.requests)
        driver.loaded()
        assertIs<MaxLoadState.Ready>(load.await())
        assertTrue(events.none { it is MaxAdEvent.LoadFailed })
        assertFalse(driver.retryPending)
        assertEquals(events, global)
        val refresh = async { controller.refresh() }
        runCurrent()
        drivers.last().fail(204)
        assertIs<MaxLoadState.Failed>(refresh.await())
        assertEquals(1, events.filterIsInstance<MaxAdEvent.LoadFailed>().size)
        assertEquals(events, global)
        controller.close()
    }

    @Test fun bannerRetryWaitsWhileHiddenAndWholeDeadlineRetiresIt() = runTest {
        for (returnVisible in listOf(false, true)) {
            val drivers = mutableListOf<FakeBanner>()
            val events = mutableListOf<MaxAdEvent>()
            val controller = MaxBannerController(
                create = { placement, _, event -> FakeBanner(placement.id, event).also(drivers::add) },
                onEvent = events::add, dispatcher = StandardTestDispatcher(testScheduler),
                permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L),
                scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job])))
            controller.bind(MaxPlacement("banner", MaxAdUnitIds(ios = "ios")), MaxBannerConfiguration(loadTimeout = 3.seconds))
            controller.setVisible(true)
            controller.enqueueRefresh()
            runCurrent()
            val driver = drivers.single()
            driver.fail(-1000)
            controller.setVisible(false)
            advanceTimeBy(2.seconds)
            runCurrent()
            assertEquals(1, driver.requests)
            if (returnVisible) {
                controller.setVisible(true)
                runCurrent()
                assertEquals(2, driver.requests)
                driver.loaded()
                runCurrent()
                assertIs<MaxLoadState.Ready>(controller.state.value)
            } else {
                advanceTimeBy(1.seconds)
                runCurrent()
                assertTrue(driver.closed)
                assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxAdEvent.LoadFailed>(events.single()).error.kind)
            }
            controller.close()
        }
    }

    private class FakeBanner(private val placement: String, private val event: (MaxAdEvent) -> Unit) : MaxBannerHandle<Any> {
        override val view = Any()
        var requests = 0
        var closed = false
        var busy = false
        var retryPending = false
            private set
        var attempt = 0
            private set
        override fun setRetryPending(pending: Boolean) { retryPending = pending }
        override fun prepareAttempt(attempt: Int) { this.attempt = attempt }
        private var started: (() -> Unit)? = null
        override fun observeRequests(onStart: () -> Unit) { started = onStart }
        fun automaticRequest() {
            busy = true
            started?.invoke()
        }
        override fun preload(): Boolean {
            if (busy) return false
            busy = true
            requests++
            return true
        }
        override fun refresh() = Unit
        override fun setVisible(visible: Boolean) = Unit
        override fun close() { closed = true }
        fun fail(code: Long = 204) {
            busy = false
            event(MaxAdEvent.LoadFailed(placement, MaxAdError(MaxAdErrorKind.Load, "Load failed", code)))
        }
        fun loaded(unit: String = "unit") {
            busy = false
            event(MaxAdEvent.Loaded(placement, MaxAdInfo(unit, null, null, null, null, null)))
        }
    }
}
