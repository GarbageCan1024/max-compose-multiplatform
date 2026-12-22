package dev.garbage.max.cmp.compose

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class MaxNativePoolViewTest {
    @Test fun noFillWaitsForExternalRefillAndChecksResumeAgainBeforeTaking() = runTest {
        val lifecycle = MutableStateFlow(Lifecycle.State.RESUMED)
        val ready = MutableStateFlow(0)
        var requests = 0
        var takes = 0
        val waiting = async {
            awaitNativeLease(lifecycle, ready, take = {
                takes++
                if (ready.value == 0) null else "replacement".also { ready.value = 0 }
            }) { requests++ }
        }
        runCurrent()
        assertEquals(1, requests)
        lifecycle.value = Lifecycle.State.STARTED
        ready.value = 1
        runCurrent()
        assertEquals(1, takes)
        assertFalse(waiting.isCompleted)
        ready.value = 0 // A different slot took the first refill.
        lifecycle.value = Lifecycle.State.RESUMED
        runCurrent()
        assertFalse(waiting.isCompleted)
        ready.value = 1
        assertEquals("replacement", waiting.await())
        assertEquals(1, requests)
        assertEquals(3, takes)
    }

    @Test fun leavingAnEmptySlotCancelsItsWaitForARefill() = runTest {
        val ready = MutableStateFlow(0)
        var takes = 0
        val waiting = async {
            awaitNativeLease<String>(MutableStateFlow(Lifecycle.State.RESUMED), ready, take = { takes++; null }) {}
        }
        runCurrent()
        waiting.cancelAndJoin()
        ready.value = 1
        runCurrent()
        assertEquals(1, takes)
    }
}
