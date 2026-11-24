package dev.garbage.max.cmp

import android.content.ComponentCallbacks2
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidMemoryCallbacksTest {
    @Test fun uiHiddenAndBackgroundStillReduceInventory() {
        val reports = mutableListOf<MaxNativeMemoryPressure>()
        val callbacks = AndroidMemoryCallbacks { reports += it }
        callbacks.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        callbacks.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(List(2) { MaxNativeMemoryPressure.Moderate }, reports)
    }

    @Test fun intermediateRunningAndBackgroundLevelsAreNotLost() {
        val reports = mutableListOf<MaxNativeMemoryPressure>()
        val callbacks = AndroidMemoryCallbacks { reports += it }
        // Running-low range, running-critical range, background range, complete range.
        listOf(12, 17, 65, 85).forEach(callbacks::onTrimMemory)
        assertEquals(listOf(
            MaxNativeMemoryPressure.Moderate, MaxNativeMemoryPressure.Critical,
            MaxNativeMemoryPressure.Moderate, MaxNativeMemoryPressure.Critical,
        ), reports)
    }

    @Test fun lowRunningLevelDoesNotOverrideExistingPressure() {
        val reports = mutableListOf<MaxNativeMemoryPressure>()
        val callbacks = AndroidMemoryCallbacks { reports += it }
        callbacks.onLowMemory()
        callbacks.onTrimMemory(5)
        assertEquals(listOf(MaxNativeMemoryPressure.Critical), reports)
    }

    @Test fun requiredLegacyCallbackStillReleasesCriticalInventory() {
        val reports = mutableListOf<MaxNativeMemoryPressure>()
        AndroidMemoryCallbacks { reports += it }.onLowMemory()
        assertEquals(listOf(MaxNativeMemoryPressure.Critical), reports)
    }
}
