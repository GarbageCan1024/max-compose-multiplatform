package dev.garbage.max.cmp.compose

import dev.garbage.max.cmp.*
import kotlin.test.Test
import kotlin.test.assertTrue

class MaxNetworkDiagnosticTest {
    @Test fun failedBidKeepsNetworkVersionAndErrorCodeInItsDiagnosticDetail() {
        val network = MaxMediatedNetwork("Network", "AdapterClass", "2.3", "4.5", MaxAdapterStatus.Initializing)
        val response = MaxNetworkResponse(MaxNetworkLoadState.Failed, network, 127, true, -500, "Timed out")
        val detail = response.diagnosticDetail()
        for (value in listOf("Network", "AdapterClass", "adapter 2.3", "SDK 4.5", "Initializing", "Failed", "127 ms", "bidding", "code -500", "Timed out")) {
            assertTrue(value in detail, "Missing $value in $detail")
        }
    }
}
