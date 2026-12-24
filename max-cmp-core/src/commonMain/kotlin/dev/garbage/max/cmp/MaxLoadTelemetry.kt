package dev.garbage.max.cmp

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Inherits a business label within a request scope. Explicit request and policy labels take precedence. */
public class MaxLoadTag(public val value: String) : AbstractCoroutineContextElement(Key) {
    public companion object Key : CoroutineContext.Key<MaxLoadTag>
}

/** The action that initiated the load, independent of its outcome. */
public enum class MaxLoadOrigin { Host, NativeFeed, BannerAutoRefresh, ReloadAfterDisplay, AppOpenStartup, AppOpenReturn }

/** Outcome of one request attempt. A retry may follow even when this attempt failed. */
public sealed interface MaxLoadResult {
    public data object Loaded : MaxLoadResult
    public data class NoFill(public val error: MaxAdError) : MaxLoadResult
    public data class Failed(public val error: MaxAdError) : MaxLoadResult
    public data object TimedOut : MaxLoadResult
    public data object Cancelled : MaxLoadResult
    public data object Discarded : MaxLoadResult
}

/**
 * Identity and context for one request attempt. Match start and finish events by [id].
 * [attempt] starts at one and advances for retries within the same load.
 */
public data class MaxLoadAttempt(
    public val id: Long,
    public val placementId: String,
    public val format: MaxFormat,
    public val attempt: Int,
    public val origin: MaxLoadOrigin,
    public val tag: String?,
    public val adUnitId: String? = null,
)

/**
 * Per-attempt diagnostics observed via [MaxAds.loadTelemetry]. [Started] and [Finished]
 * describe a request. [InventoryExpired] reports cache expiry outside a request.
 */
public sealed interface MaxLoadTelemetry {
    public data class Started(public val request: MaxLoadAttempt) : MaxLoadTelemetry
    public data class Finished(
        public val request: MaxLoadAttempt,
        public val result: MaxLoadResult,
        public val elapsedMillis: Long,
        public val ad: MaxAdInfo? = null,
    ) : MaxLoadTelemetry
    public data class InventoryExpired(public val placementId: String, public val format: MaxFormat) : MaxLoadTelemetry
}

internal class MaxLoadTrace(val request: MaxLoadAttempt, val startedAt: TimeMark = TimeSource.Monotonic.markNow())

internal fun MaxAdError.toLoadResult(): MaxLoadResult = when {
    kind == MaxAdErrorKind.Timeout -> MaxLoadResult.TimedOut
    kind == MaxAdErrorKind.Load && platformCode == 204L -> MaxLoadResult.NoFill(this)
    else -> MaxLoadResult.Failed(this)
}
