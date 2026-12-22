package dev.garbage.max.cmp

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class MaxInjectedLifecycleTest {
    @Test
    fun injectedColdStartChecksPermissionAndPresentationBeforeAndAfterLoading() = runTest {
        val environment = object : MaxAppOpenEnvironment {
            override val dispatcher = StandardTestDispatcher(testScheduler)
            override val foreground = MutableStateFlow(true)
            override val initialization = MaxInitializationState.Ready(null, false)
            override val requestPermission = MutableStateFlow(true)
            override var anotherAdShowing = false
            override val clickSequence = 0L
        }
        val controller = StubFullScreen()
        suspend fun coldStart() = MaxAppOpenCoordinator(controller, "injected", environment).showAtColdStart { true }

        environment.requestPermission.value = false
        assertNull(coldStart())
        controller.state.value = MaxLoadState.Idle
        assertNull(coldStart())
        assertEquals(0, controller.loads)

        environment.requestPermission.value = true
        environment.anotherAdShowing = true
        assertNull(coldStart())
        assertEquals(0, controller.loads)

        environment.anotherAdShowing = false
        controller.onLoad = { environment.requestPermission.value = false }
        assertNull(coldStart())
        environment.requestPermission.value = true
        controller.state.value = MaxLoadState.Idle
        controller.onLoad = { environment.anotherAdShowing = true }
        assertNull(coldStart())
        assertEquals(2, controller.loads)
        assertEquals(0, controller.shows)

        environment.anotherAdShowing = false
        assertIs<MaxShowResult.Dismissed>(coldStart())
        assertEquals(1, controller.shows)
    }

    @Test
    fun disabledClicksAreForgottenAndBackgroundClicksSuppressExactlyOneReturn() = runTest {
        var clicks = 0L
        val time = TestTimeSource()
        val environment = object : MaxAppOpenEnvironment {
            override val dispatcher = StandardTestDispatcher(testScheduler)
            override val foreground = MutableStateFlow(true)
            override val initialization = MaxInitializationState.Idle
            override val requestPermission = MutableStateFlow(true)
            override val anotherAdShowing = false
            override val clickSequence get() = clicks
            override fun markNow() = time.markNow()
        }
        val coordinator = MaxAppOpenCoordinator(StubFullScreen(), "injected", environment,
            MaxAppOpenPolicy(minimumBackground = 0.seconds))
        clicks++
        coordinator.onBackground()
        assertIs<MaxAppOpenReturn.Blocked>(coordinator.evaluateReturn { false }) // Default is off.
        coordinator.setSkipAfterAdClick(false)
        clicks++
        coordinator.setSkipAfterAdClick(true)
        coordinator.onBackground()
        assertIs<MaxAppOpenReturn.Blocked>(coordinator.evaluateReturn { false })
        coordinator.onBackground()
        clicks++
        assertIs<MaxAppOpenReturn.ReturnedFromAdClick>(coordinator.evaluateReturn { false })
        coordinator.onBackground()
        assertIs<MaxAppOpenReturn.Blocked>(coordinator.evaluateReturn { false })
        clicks++
        coordinator.setSkipAfterAdClick(false)
        coordinator.setSkipAfterAdClick(true)
        coordinator.onBackground()
        assertIs<MaxAppOpenReturn.ReturnedFromAdClick>(coordinator.evaluateReturn { false })
        clicks++
        coordinator.stop()
        coordinator.onBackground()
        assertIs<MaxAppOpenReturn.Blocked>(coordinator.evaluateReturn { false })
    }

    @Test
    fun injectedClockDeterminesAwayDurationAndCooldown() = runTest {
        val time = TestTimeSource()
        var clicks = 0L
        val controller = StubFullScreen()
        val environment = object : MaxAppOpenEnvironment {
            override val dispatcher = StandardTestDispatcher(testScheduler)
            override val foreground = MutableStateFlow(true)
            override val initialization = MaxInitializationState.Idle
            override val requestPermission = MutableStateFlow(true)
            override val anotherAdShowing = false
            override val clickSequence get() = clicks
            override fun markNow() = time.markNow()
        }
        val coordinator = MaxAppOpenCoordinator(controller, "injected", environment,
            MaxAppOpenPolicy(minimumBackground = 5.seconds, cooldown = 20.seconds))
        coordinator.setSkipAfterAdClick(true)
        coordinator.onBackground()
        clicks++
        time += 4.seconds
        assertIs<MaxAppOpenReturn.AwayTooShort>(coordinator.evaluateReturn { true })
        coordinator.onBackground()
        time += 5.seconds
        assertIs<MaxAppOpenReturn.Attempted>(coordinator.evaluateReturn { true })
        coordinator.onBackground()
        time += 6.seconds
        assertEquals(14.seconds, assertIs<MaxAppOpenReturn.CoolingDown>(coordinator.evaluateReturn { true }).remaining)
        assertEquals(1, controller.shows)
    }

    @Test
    fun injectedKeyedHostOwnershipProtectsTheSuccessor() = runTest {
        val session = StubFeed()
        val owner = MaxNativeFeedHostOwner(session, StandardTestDispatcher(testScheduler))
        val old = owner.attach()
        val current = owner.attach()
        assertFalse(old.isCurrent.value)
        current.setActive(true)
        current.updateWindow(MaxNativeFeedWindow(listOf("current")))
        old.setActive(false)
        old.updateWindow(MaxNativeFeedWindow(listOf("stale")))
        old.close()
        assertTrue(session.active)
        assertEquals(listOf("current"), session.window.visible)
        current.close()
        assertFalse(session.active)
        owner.close()
        assertFalse(current.isCurrent.value)
        assertEquals(null, MaxNoOpAds.consentControls)
        assertEquals(null, MaxNoOpAds.publisherControls)
        assertEquals(null, MaxNoOpAds.diagnostics)
        assertEquals(null, MaxNoOpAds.appOpenEnvironment)
    }

    private class StubFullScreen : MaxFullScreenControl {
        val ad = MaxAdInfo("unit", null, null, null, null, null)
        override val state = MutableStateFlow<MaxLoadState>(MaxLoadState.Ready(ad))
        var shows = 0
        var loads = 0
        var onLoad: () -> Unit = {}
        override suspend fun load(): MaxLoadState {
            loads++
            onLoad()
            state.value = MaxLoadState.Ready(ad)
            return state.value
        }
        override suspend fun cancelPreload() = Unit
        override suspend fun show(): MaxShowResult { shows++; return MaxShowResult.Dismissed(ad, null) }
        override suspend fun close() = Unit
    }

    private class StubFeed : MaxNativeFeedControl {
        override val state = MutableStateFlow<Map<String, MaxNativeSlotState>>(emptyMap())
        var active = false
        var window = MaxNativeFeedWindow(emptyList())
        override suspend fun updateWindow(window: MaxNativeFeedWindow) { this.window = window }
        override suspend fun setActive(active: Boolean) { this.active = active }
        override suspend fun retryFailed() = Unit
        override suspend fun mount(slotId: String, canRender: (MaxNativeLease) -> Boolean): MaxNativeLease? = null
        override suspend fun release(slotId: String, lease: MaxNativeLease) = Unit
        override suspend fun close() = Unit
    }
}
