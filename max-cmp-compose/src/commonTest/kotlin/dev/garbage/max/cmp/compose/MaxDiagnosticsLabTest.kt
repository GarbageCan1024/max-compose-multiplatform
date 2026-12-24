package dev.garbage.max.cmp.compose

import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAdManager
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxFormat
import dev.garbage.max.cmp.MaxFullScreenControl
import dev.garbage.max.cmp.MaxNoOpAds
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.MaxPreloadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MaxDiagnosticsLabTest {
    @Test fun missingPlatformIdsAndDuplicateOwnersDoNotDisableOtherPlacements() = runTest {
        val errors = mutableListOf<String>()
        val manager = object : MaxAdManager by MaxNoOpAds {
            override suspend fun openFullScreen(
                format: MaxFormat,
                placement: MaxPlacement,
                policy: MaxPreloadPolicy,
                onEvent: (MaxAdEvent) -> Unit,
            ): MaxFullScreenControl {
                require(placement.adUnitIds.android.isNotBlank()) { "Missing Android ID" }
                check(placement.id != "busy") { "Already open" }
                if (placement.id == "cancelled") throw CancellationException()
                return MaxNoOpAds.openFullScreen(format, placement, policy, onEvent)
            }
        }
        fun slot(id: String, android: String = "unit") =
            MaxDiagnosticPlacement(MaxFormat.Rewarded, MaxPlacement(id, MaxAdUnitIds(android, "ios-only")))
        assertNull(manager.openDiagnosticFullScreen(slot("missing", "")) { errors += it })
        assertNull(manager.openDiagnosticFullScreen(slot("busy")) { errors += it })
        assertFailsWith<CancellationException> {
            manager.openDiagnosticFullScreen(slot("cancelled")) { errors += it }
        }
        val opened = assertNotNull(manager.openDiagnosticFullScreen(slot("valid")) { errors += it })
        opened.close()
        assertEquals(
            listOf(
                "Invalid full-screen placement. Check the format and platform ad unit ID.",
                "Could not open the full-screen placement. Check whether another controller owns it.",
            ),
            errors,
        )
    }
}
