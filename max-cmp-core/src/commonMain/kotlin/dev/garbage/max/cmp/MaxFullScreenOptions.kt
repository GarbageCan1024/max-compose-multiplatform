package dev.garbage.max.cmp

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The first retry uses [MaxPreloadPolicy.retryDelay]. Each later delay is multiplied
 * by [multiplier] and capped at [maximumDelay], which must cover the initial delay.
 */
public data class MaxRetryBackoff(
    public val multiplier: Double = 2.0,
    public val maximumDelay: Duration = 30.seconds,
) {
    init {
        require(multiplier.isFinite() && multiplier >= 1.0)
        require(maximumDelay.isFinite() && maximumDelay.isPositive())
    }

    internal fun validate(initialDelay: Duration) {
        require(initialDelay.isFinite() && initialDelay.isPositive())
        require(maximumDelay >= initialDelay) { "The maximum retry delay must not be smaller than the initial delay." }
    }
}

/**
 * Adapter extras for one load, overriding matching [MaxPlacement] keys. [tag] labels
 * telemetry and takes precedence over [MaxLoadTag]. Changing only the tag reuses inventory.
 */
public data class MaxFullScreenRequest(
    public val networkExtras: Map<String, String> = emptyMap(),
    public val localExtras: Map<String, MaxLocalExtra> = emptyMap(),
    public val tag: String? = null,
)

/**
 * Overrides for one presentation. Null values keep the placement defaults and current
 * SDK audio setting. [customData] is limited to 8 KiB in UTF-8. A [muted] override is
 * restored to the current SDK setting after the presentation.
 */
public data class MaxFullScreenShowOptions(
    public val placement: String? = null,
    public val customData: String? = null,
    public val muted: Boolean? = null,
) {
    init {
        require(customData == null || customData.encodeToByteArray().size <= 8192)
    }
}

/**
 * Snapshot of fresh cached ads. [remainingLifetime] is the shortest known time to
 * expiration, or null if unavailable. The SDK rechecks readiness when showing.
 */
public data class MaxFullScreenAvailability(
    public val cachedAds: Int,
    public val remainingLifetime: Duration?,
) {
    public val isReady: Boolean get() = cachedAds > 0
}
