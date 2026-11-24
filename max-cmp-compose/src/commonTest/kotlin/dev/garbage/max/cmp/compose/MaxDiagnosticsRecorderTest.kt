package dev.garbage.max.cmp.compose

import dev.garbage.max.cmp.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class MaxDiagnosticsRecorderTest {
    @Test
    fun stampsMergedEventsAndKeepsSequenceAcrossClearAndCapacityTrimming() = runTest {
        val source = object : MaxAdSource {
            override val canRequestAds = MutableStateFlow(true)
            override val events = MutableSharedFlow<MaxAdEvent>(extraBufferCapacity = 8)
            override val loadTelemetry = MutableSharedFlow<MaxLoadTelemetry>(extraBufferCapacity = 8)
        }
        val time = Instant.fromEpochMilliseconds(1000)
        val recorder = MaxDiagnosticsRecorder(capacity = 2, clock = { time })
        backgroundScope.launch { recorder.record(source) }
        runCurrent()
        val ad = MaxAdInfo("unit", null, null, null, null, null)
        source.events.emit(MaxAdEvent.Expanded("banner", ad))
        runCurrent()
        source.loadTelemetry.emit(MaxLoadTelemetry.Started(
            MaxLoadAttempt(7, "banner", MaxFormat.Banner, 1, MaxLoadOrigin.Host, "home"),
        ))
        runCurrent()
        source.events.emit(MaxAdEvent.Collapsed("banner", ad))
        runCurrent()
        assertEquals(listOf(3L, 2L), recorder.entries.value.map { it.sequence })
        assertTrue(recorder.entries.value.all { it.receivedAt == time })
        assertTrue(MaxDiagnosticFilter(group = MaxDiagnosticGroup.Interaction).matches(recorder.entries.value.first()))
        assertTrue(MaxDiagnosticFilter(group = MaxDiagnosticGroup.Load, tag = "HOME").matches(recorder.entries.value.last()))
        assertFalse(MaxDiagnosticFilter(tag = "home").matches(recorder.entries.value.first()))
        recorder.clear()
        assertTrue(recorder.entries.value.isEmpty())
        source.events.emit(MaxAdEvent.Clicked("banner", ad))
        runCurrent()
        assertEquals(4L, recorder.entries.value.single().sequence)
    }
}
