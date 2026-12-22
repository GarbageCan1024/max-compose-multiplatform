package dev.garbage.max.cmp

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MaxNativeManagerInjectionTest {
    @Test
    fun cancelledInjectedBindingDeactivatesOnlyItsOwnHost() = runTest {
        val native = NativePort()
        val owner = MaxNativeFeedHostOwner(native.feed, StandardTestDispatcher(testScheduler))
        val first = owner.attach()
        first.setActive(true)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { owner.attach() }
        async { pending.cancel() }.await()
        pending.join()
        assertTrue(pending.isCancelled)
        assertTrue(first.isCurrent.value)
        assertTrue(native.hostActive)
        val successor = owner.attach()
        assertFalse(first.isCurrent.value)
        successor.setActive(true)
        first.close()
        assertTrue(native.hostActive)
        owner.close()
        assertFalse(native.hostActive)
    }

    @Test
    fun managerDefaultsUseInjectedNativeControlsWithoutTheProcessSingleton() = runTest {
        val native = NativePort()
        val manager = object : MaxAdManager {
            override val nativeFeeds = native
            override val state = MaxNoOpAds.state
            override val consent = MaxNoOpAds.consent
            override val canRequestAds = MutableStateFlow(true)
            override val events = MaxNoOpAds.events
            override val loadTelemetry = MaxNoOpAds.loadTelemetry
            override suspend fun initialize(configuration: MaxConfiguration, options: MaxStartupOptions) = state.value
            override suspend fun showPrivacyOptions() = consent.value
            override suspend fun openFullScreen(format: MaxFormat, placement: MaxPlacement, policy: MaxPreloadPolicy, onEvent: (MaxAdEvent) -> Unit) =
                MaxNoOpAds.openFullScreen(format, placement, policy, onEvent)
            override suspend fun openBanner(placement: MaxPlacement, configuration: MaxBannerConfiguration, onEvent: (MaxAdEvent) -> Unit) =
                MaxNoOpAds.openBanner(placement, configuration, onEvent)
        }
        val placement = MaxPlacement("feed", MaxAdUnitIds("android", "ios"))
        assertSame(native.feed, manager.openNativeFeedControl(placement, sessionKey = "screen"))
        assertEquals("screen", native.key)
        manager.awaitNativeFeedCapacity()
        assertTrue(native.waited)
        manager.nativeFeeds.setReuseUnshownAds(true)
        assertTrue(native.reuseUnshownAds.value)
        manager.nativeFeeds.setMemoryPressure(MaxNativeMemoryPressure.Critical)
        assertEquals(MaxNativeMemoryPressure.Critical, native.memoryPressure.value)
        manager.nativeFeeds.closeSession("screen")
        manager.nativeFeeds.clear()
        assertEquals(listOf("screen", "all"), native.closed)
    }

    private class NativePort : MaxNativeFeedControls {
        override val maximumAds = 4
        override val maximumConcurrentLoads = 1
        override val limits = MaxNativeFeedLimits()
        override val state = MutableStateFlow(MaxNativeFeedInventoryState(0, 0, 0))
        override val memoryPressure = MutableStateFlow(MaxNativeMemoryPressure.Normal)
        override val reuseUnshownAds = MutableStateFlow(false)
        var key: String? = null
        var hostActive = false
        var waited = false
        val closed = mutableListOf<String>()
        val feed = object : MaxNativeFeedControl {
            override val state = MutableStateFlow<Map<String, MaxNativeSlotState>>(emptyMap())
            override suspend fun updateWindow(window: MaxNativeFeedWindow) = Unit
            override suspend fun setActive(active: Boolean) { hostActive = active }
            override suspend fun retryFailed() = Unit
            override suspend fun mount(slotId: String, canRender: (MaxNativeLease) -> Boolean): MaxNativeLease? = null
            override suspend fun release(slotId: String, lease: MaxNativeLease) = Unit
            override suspend fun close() = Unit
        }
        override suspend fun setReuseUnshownAds(enabled: Boolean) { reuseUnshownAds.value = enabled }
        override suspend fun awaitCapacity() { waited = true }
        override suspend fun open(placement: MaxPlacement, policy: MaxNativePoolPolicy, reuseUnshownAds: Boolean, onEvent: (MaxAdEvent) -> Unit) = feed
        override suspend fun open(placement: MaxPlacement, policy: MaxNativePoolPolicy, retention: MaxNativeRetentionPolicy, reuseUnshownAds: Boolean, onEvent: (MaxAdEvent) -> Unit) = feed
        override suspend fun session(key: String, placement: MaxPlacement, policy: MaxNativePoolPolicy, retention: MaxNativeRetentionPolicy, reuseUnshownAds: Boolean, onEvent: (MaxAdEvent) -> Unit): MaxNativeFeedControl {
            this.key = key
            return feed
        }
        override suspend fun closeSession(key: String) { closed += key }
        override suspend fun clear() { closed += "all" }
        override suspend fun setMemoryPressure(value: MaxNativeMemoryPressure) { memoryPressure.value = value }
    }
}
