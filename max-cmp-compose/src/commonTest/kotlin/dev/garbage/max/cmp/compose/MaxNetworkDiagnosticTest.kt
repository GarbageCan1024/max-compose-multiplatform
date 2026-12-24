package dev.garbage.max.cmp.compose

import dev.garbage.max.cmp.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaxNetworkDiagnosticTest {
    @Test fun publisherSummaryOmitsIdentifierAndSegmentKeysAndValues() {
        val publisher = MaxPublisherInfo("private", mapOf(731 to listOf(927, 865)))
        assertEquals("Publisher identifier: set · Segments: 1", publisher.diagnosticDetail())
        assertEquals("Publisher identifier: unset · Segments: 0", MaxPublisherInfo().diagnosticDetail())
    }

    @Test fun initializationConsentAndAdFailuresExposeCodesWithoutNativeMessages() {
        val error = MaxAdError(MaxAdErrorKind.Timeout, "private SDK details", -1L, -2L, "private network details")
        for (summary in listOf(
            MaxInitializationState.Failed(error).diagnosticDetail(),
            MaxConsentState(error = error).diagnosticDetail(),
            MaxAdEvent.LoadFailed("home", error).diagnosticDetail(),
            MaxAdEvent.DisplayFailed("home", error).diagnosticDetail(),
        )) {
            assertTrue("Timeout" in summary && "code -1" in summary && "network code -2" in summary)
            assertFalse("private" in summary)
        }
    }

    @Test fun failedBidKeepsNetworkVersionAndErrorCodeInItsDiagnosticDetail() {
        val network = MaxMediatedNetwork("Network", "AdapterClass", "2.3", "4.5", MaxAdapterStatus.Initializing)
        val response = MaxNetworkResponse(MaxNetworkLoadState.Failed, network, 127, true, -500, "private network details")
        val detail = response.diagnosticDetail()
        assertFalse("private" in detail)
        for (value in listOf("Network", "AdapterClass", "adapter 2.3", "SDK 4.5", "Initializing", "Failed", "127 ms", "bidding", "code -500")) {
            assertTrue(value in detail, "Missing $value in $detail")
        }
    }
}
