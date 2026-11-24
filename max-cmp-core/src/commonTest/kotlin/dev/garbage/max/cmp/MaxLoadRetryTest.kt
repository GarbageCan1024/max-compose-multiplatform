package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaxLoadRetryTest {
    @Test fun maxNetworkAndInternalFailuresAreRetryableWithoutChangingTheirNativeCodes() {
        for (code in listOf(null, -1L, -1000L, -1001L, -1009L, -5201L, -5209L)) {
            assertTrue(MaxAdError(MaxAdErrorKind.Load, "Transient", code).isRetryableLoadFailure(), "code=$code")
        }
        assertTrue(MaxAdError(MaxAdErrorKind.Timeout, "Timeout").isRetryableLoadFailure())
        for (kind in MaxAdErrorKind.entries.filter { it != MaxAdErrorKind.Load && it != MaxAdErrorKind.Timeout }) {
            assertFalse(MaxAdError(kind, "Not a load failure", -1000).isRetryableLoadFailure(), "kind=$kind")
        }
    }
}
