package dev.garbage.max.cmp.compose

import dev.garbage.max.cmp.MaxAdError
import dev.garbage.max.cmp.MaxAdErrorKind
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxFormat
import dev.garbage.max.cmp.MaxLoadAttempt
import dev.garbage.max.cmp.MaxLoadOrigin
import dev.garbage.max.cmp.MaxLoadResult
import dev.garbage.max.cmp.MaxLoadTelemetry
import dev.garbage.max.cmp.MaxAdInfo
import dev.garbage.max.cmp.MaxAdValue
import dev.garbage.max.cmp.MaxRevenuePrecision
import dev.garbage.max.cmp.MaxReward
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaxDiagnosticFilterTest {
    @Test
    fun combinesCategoriesAndRetainsRevenueRewardAndInstanceDetails() {
        val ad = MaxAdInfo("unit", null, null, null, null, null, instanceId = 91)
        val paid = MaxAdEvent.Paid("home", ad, MaxAdValue(123, MaxRevenuePrecision.Estimated))
        val clicked = MaxAdEvent.Clicked("home", ad)
        val reward = MaxAdEvent.RewardEarned("home", MaxReward(3, "coins"))
        val filter = MaxDiagnosticFilter(groups = setOf(MaxDiagnosticGroup.Revenue, MaxDiagnosticGroup.Interaction))
        assertTrue(filter.matches(MaxDiagnosticEntry.AdEvent(paid)))
        assertTrue(filter.matches(MaxDiagnosticEntry.AdEvent(clicked)))
        assertFalse(filter.matches(MaxDiagnosticEntry.AdEvent(reward)))
        assertTrue(paid.diagnosticDetail().contains("Estimated"))
        assertTrue(paid.diagnosticDetail().contains("inst 91"))
        assertEquals("inst 91", clicked.diagnosticDetail())
        assertEquals("3 coins", reward.diagnosticDetail())
        assertFalse(filter.copy(severities = setOf(MaxDiagnosticSeverity.Error)).matches(MaxDiagnosticEntry.AdEvent(paid)))
    }

    @Test
    fun filtersBySeverityPlacementAndEventTypeTogether() {
        val error = MaxDiagnosticEntry.AdEvent(
            MaxAdEvent.DisplayFailed("Home-Banner", MaxAdError(MaxAdErrorKind.Display, "not displayed")),
        )
        val timeout = MaxDiagnosticEntry.Load(
            MaxLoadTelemetry.Finished(
                MaxLoadAttempt(1, "Home-Banner", MaxFormat.Banner, 1, MaxLoadOrigin.BannerAutoRefresh, "home"),
                MaxLoadResult.TimedOut,
                25_000,
            ),
        )
        val filter = MaxDiagnosticFilter(MaxDiagnosticSeverity.Warning, " HOME ", "timedout", loadsOnly = true)
        assertTrue(filter.matches(timeout))
        assertFalse(filter.matches(error))
        assertFalse(filter.copy(placement = "settings").matches(timeout))
        assertFalse(filter.copy(eventType = "started").matches(timeout))
        assertEquals(MaxDiagnosticSeverity.Error, error.severity)
    }
}
