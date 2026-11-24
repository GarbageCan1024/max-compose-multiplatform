package dev.garbage.max.cmp

import kotlin.test.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class MaxRetryPolicyValidationTest {
    @Test fun everyPolicyRequiresPositiveDelaysAndConsistentBounds() {
        for (delay in listOf(Duration.ZERO, (-1).seconds, Duration.INFINITE)) {
            assertFailsWith<IllegalArgumentException> { MaxPreloadPolicy(retryDelay = delay) }
            assertFailsWith<IllegalArgumentException> { MaxNativePoolPolicy(retryDelay = delay) }
            assertFailsWith<IllegalArgumentException> { MaxBannerConfiguration(retryDelay = delay) }
            assertFailsWith<IllegalArgumentException> { MaxRetryBackoff(maximumDelay = delay) }
        }
        assertFailsWith<IllegalArgumentException> { MaxRetryBackoff().validate(31.seconds) }
        assertFailsWith<IllegalArgumentException> { MaxNativePoolPolicy(retryDelay = 31.seconds) }
        assertFailsWith<IllegalArgumentException> { MaxBannerConfiguration(retryDelay = 31.seconds) }
        assertFailsWith<IllegalArgumentException> { MaxNativePoolPolicy(attempts = 0) }
        assertFailsWith<IllegalArgumentException> { MaxBannerConfiguration(attempts = 0) }
        MaxNativePoolPolicy(attempts = 11)
        MaxPreloadPolicy(attempts = 11)
        MaxBannerConfiguration(attempts = 11)
    }
}
