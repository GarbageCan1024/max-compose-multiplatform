package dev.garbage.max.cmp

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Internal callback bounds. Consent forms being read by a caller have no deadline. */
internal object MaxCallbackTimeouts {
    val initialization = 40.seconds
    val consentInfo = 20.seconds
    val consentHost = 2.seconds
    val trackingForeground = 5.seconds
    val trackingPrompt = 60.seconds
    val abandonedForm = 5.minutes
}

internal suspend fun awaitMaxHost(timeout: Duration, available: () -> Boolean): Boolean =
    withTimeoutOrNull(timeout) {
        while (!available()) delay(50.milliseconds)
        true
    } == true
