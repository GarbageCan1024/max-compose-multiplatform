package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MaxNativeStartupSettingsTest {
    private val config = MaxConfiguration(
        sdkKey = "test-key", publisher = MaxPublisherInfo("next"), muted = true, verboseLogging = true,
    )
    private var publisher: String? = null
    private var muted = false
    private var verbose = false

    private fun start(rejectPublisher: Boolean = false, initialize: () -> Unit) = initializeWithNativeSettings(
        config, publisher, muted, verbose,
        setPublisher = {
            publisher = it
            if (rejectPublisher && it == "next") error("Publisher rejected")
        },
        setMuted = { muted = it },
        setVerbose = { verbose = it },
        initialize = initialize,
    )

    @Test fun rejectedHandoffRestoresSettingsAndRetryCanApplyThem() {
        val failure = IllegalStateException("Startup rejected")
        assertSame(failure, assertFailsWith<IllegalStateException> {
            start {
                assertEquals("next", publisher)
                assertTrue(muted && verbose)
                throw failure
            }
        })
        assertEquals(null, publisher)
        assertFalse(muted || verbose)
        start {}
        assertEquals("next", publisher)
        assertTrue(muted && verbose)
    }

    @Test fun rejectedPublisherRestoresPreviousIdentityBeforeStartup() {
        publisher = "original"
        var started = false
        assertFailsWith<IllegalStateException> {
            start(rejectPublisher = true) { started = true }
        }
        assertFalse(started)
        assertEquals("original", publisher)
        assertFalse(muted || verbose)
    }
}
