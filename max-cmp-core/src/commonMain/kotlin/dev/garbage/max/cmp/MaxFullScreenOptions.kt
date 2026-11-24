package dev.garbage.max.cmp

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Applies to retries of an individual load; the first retry uses the policy delay. */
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

public data class MaxFullScreenRequest(
    public val networkExtras: Map<String, String> = emptyMap(),
    public val localExtras: Map<String, MaxLocalExtra> = emptyMap(),
    public val tag: String? = null,
)

public data class MaxFullScreenShowOptions(
    public val placement: String? = null,
    public val customData: String? = null,
    public val muted: Boolean? = null,
) {
    init {
        require(customData == null || customData.encodeToByteArray().size <= 8192)
    }
}

public data class MaxFullScreenAvailability(
    public val cachedAds: Int,
    public val remainingLifetime: Duration?,
) {
    public val isReady: Boolean get() = cachedAds > 0
}
