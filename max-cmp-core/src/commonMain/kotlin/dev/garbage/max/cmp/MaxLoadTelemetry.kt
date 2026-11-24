package dev.garbage.max.cmp

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Inherits a business label within a request scope. Explicit request and policy labels take precedence. */
public class MaxLoadTag(public val value: String) : AbstractCoroutineContextElement(Key) {
    public companion object Key : CoroutineContext.Key<MaxLoadTag>
}

public enum class MaxLoadOrigin { Host, NativeFeed, BannerAutoRefresh, ReloadAfterDisplay, AppOpenStartup, AppOpenReturn }

public sealed interface MaxLoadResult {
    public data object Loaded : MaxLoadResult
    public data class NoFill(public val error: MaxAdError) : MaxLoadResult
    public data class Failed(public val error: MaxAdError) : MaxLoadResult
    public data object TimedOut : MaxLoadResult
    public data object Cancelled : MaxLoadResult
    public data object Discarded : MaxLoadResult
}

public data class MaxLoadAttempt(
    public val id: Long,
    public val placementId: String,
    public val format: MaxFormat,
    public val attempt: Int,
    public val origin: MaxLoadOrigin,
    public val tag: String?,
    public val adUnitId: String? = null,
)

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
