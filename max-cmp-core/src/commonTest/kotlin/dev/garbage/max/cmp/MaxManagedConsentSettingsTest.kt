package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.fail

class MaxManagedConsentSettingsTest {
    private val host = MaxManagedConsentSettings(false, "https://host.example/privacy", null, false, "other")
    private val flow = MaxManagedConsent(
        privacyPolicyUrl = "https://app.example/privacy",
        termsOfServiceUrl = "https://app.example/terms",
        showTermsInGdpr = true,
        forceGdprForTesting = true,
    )
    private val forced = MaxManagedConsentSettings(true, flow.privacyPolicyUrl, flow.termsOfServiceUrl, true, "gdpr")
    private var settings = host
    private var writes = 0

    private fun start(
        consent: MaxManagedConsent?,
        failFirstWrite: Boolean = false,
        initialize: () -> Unit,
    ) = initializeWithManagedConsent(
        flow = consent,
        url = { it },
        defaultGeography = "default",
        gdprGeography = "gdpr",
        read = { settings },
        write = {
            writes++
            settings = settings.copy(privacyPolicy = it.privacyPolicy)
            if (failFirstWrite && writes == 1) error("Rejected after the first native setter")
            settings = it
        },
        initialize = initialize,
    )

    @Test fun rejectedManagedStartRestoresHostBeforeDirectRetry() {
        val rejection = IllegalStateException("Native startup rejected")
        val failure = assertFailsWith<IllegalStateException> {
            start(flow) {
                assertEquals(forced, settings)
                throw rejection
            }
        }
        assertSame(rejection, failure)
        assertEquals(host, settings)
        start(null) { assertEquals(host, settings) }
        assertEquals(2, writes)
    }

    @Test fun rejectedSetterRollsBackAndRetryResetsTestGeography() {
        assertFailsWith<IllegalStateException> {
            start(flow, failFirstWrite = true) { fail("Should not reach SDK initialization") }
        }
        assertEquals(host, settings)
        settings = forced
        val retry = flow.copy(termsOfServiceUrl = null, forceGdprForTesting = false)
        val expected = forced.copy(termsOfService = null, geography = "default")
        start(retry) { assertEquals(expected, settings) }
        assertEquals(expected, settings)
    }
}
