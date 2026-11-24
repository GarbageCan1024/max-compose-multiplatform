package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals

class MaxBannerLoadTrackerTest {
    @Test fun retryTelemetryKeepsSequenceOriginAndNextSequenceResetsIt() {
        val started = mutableListOf<MaxLoadAttempt>()
        val finished = mutableListOf<MaxLoadAttempt>()
        val tracker = MaxBannerLoadTracker(
            MaxPlacement("banner", MaxAdUnitIds(ios = "unit")), "unit", "feed",
            startLoad = { attempt ->
                MaxLoadTrace(attempt.copy(id = started.size.toLong() + 1).also(started::add))
            },
            finishLoad = { trace, _, _ -> finished += trace.request },
        )
        tracker.start(MaxLoadOrigin.BannerAutoRefresh)
        tracker.complete(MaxLoadResult.Failed(MaxAdError(MaxAdErrorKind.Load, "network", -1000)))
        tracker.start(MaxLoadOrigin.Host, 2)
        tracker.start(MaxLoadOrigin.BannerAutoRefresh) // Native request callback for the same attempt.
        tracker.complete(MaxLoadResult.Failed(MaxAdError(MaxAdErrorKind.Load, "network", -1000)))
        tracker.start(MaxLoadOrigin.Host, 3)
        tracker.complete(MaxLoadResult.Loaded)
        tracker.start(MaxLoadOrigin.Host)
        tracker.start(MaxLoadOrigin.BannerAutoRefresh)
        tracker.complete(MaxLoadResult.Cancelled)
        tracker.start(MaxLoadOrigin.BannerAutoRefresh)
        tracker.complete(MaxLoadResult.TimedOut)
        assertEquals(listOf(1, 2, 3, 1, 1), started.map { it.attempt })
        assertEquals(listOf(MaxLoadOrigin.BannerAutoRefresh, MaxLoadOrigin.BannerAutoRefresh,
            MaxLoadOrigin.BannerAutoRefresh, MaxLoadOrigin.Host, MaxLoadOrigin.BannerAutoRefresh), started.map { it.origin })
        assertEquals(List(5) { "feed" }, started.map { it.tag })
        assertEquals(started, finished)
        assertEquals(5, started.map { it.id }.distinct().size)
    }
}
