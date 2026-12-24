package dev.garbage.max.cmp

import dev.garbage.max.cmp.nativead.NativeLayoutAssets
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Banner geometry in logical dp. Use a matching MAX ad unit for the selected format. */
public sealed interface MaxBannerSize {
    /** A 320 × 50 banner or a 728 × 90 leaderboard when the available width permits. */
    public data object Standard : MaxBannerSize
    /** A 300 × 250 MREC placement. */
    public data object MediumRectangle : MaxBannerSize
    /** An adaptive banner sized to the available width at a screen edge. */
    public data object AnchoredAdaptive : MaxBannerSize
    /** An adaptive banner for inline content. [maximumHeightDp] must be at least 32. */
    public data class InlineAdaptive(public val maximumHeightDp: Int = 90) : MaxBannerSize {
        init {
            require(maximumHeightDp >= 32)
        }
    }
}

/** Automatic delegates refresh timing to MAX. Manual lets the host request each replacement. */
public enum class MaxBannerRefresh { Automatic, Manual }

/**
 * Sizes a banner and controls its request sequence. Compose measures [availableWidthDp]
 * automatically. Platform hosts provide a positive width in logical dp.
 *
 * [attempts] includes the initial request. Retryable failures use [retryDelay] and
 * [retryBackoff] within [loadTimeout]. Use [loadTag] to correlate requests with diagnostics.
 */
public data class MaxBannerConfiguration(
    public val size: MaxBannerSize = MaxBannerSize.Standard,
    public val refresh: MaxBannerRefresh = MaxBannerRefresh.Automatic,
    public val availableWidthDp: Int = 320,
    /** Deadline for the whole request sequence, including retries and visibility waits between attempts. */
    public val loadTimeout: Duration = 30.seconds,
    public val loadTag: String? = null,
    public val attempts: Int = 2,
    public val retryDelay: Duration = 2.seconds,
    public val retryBackoff: MaxRetryBackoff = MaxRetryBackoff(),
) {
    init {
        require(availableWidthDp > 0)
        require(loadTimeout.isFinite() && loadTimeout.isPositive())
        require(attempts >= 1)
        retryBackoff.validate(retryDelay)
    }
}

/** Built-in templates for manually bound Native ads. */
public enum class MaxNativeLayout { Compact, Card }

/**
 * Creative metadata reported by MAX. Optional fields depend on the serving network.
 * Use the native renderer to bind assets and handle clicks and impressions.
 */
public data class MaxNativeInfo(
    public val ad: MaxAdInfo,
    public val title: String?,
    public val advertiser: String?,
    public val body: String?,
    public val callToAction: String?,
    public val starRating: Double?,
    public val mediaAspectRatio: Double?,
)

/**
 * A platform view and its lifecycle controls. Mount [view] on the main thread, forward
 * host visibility changes and call [close] when removing the binding.
 */
@MaxPlatformViewApi
public interface MaxEmbeddedView<T> {
    /** The platform host for the MAX view. */
    public val view: T
    /** Updates host visibility. MAX records impressions through its native views. */
    public fun setVisible(visible: Boolean)
    /** Queues a Banner refresh. Native views keep their current lease. */
    public fun refresh()
    /** Releases the binding. Repeated calls are safe. */
    public fun close()
}

internal interface MaxNativeCreative {
    val info: MaxNativeInfo
    val layoutAssets: NativeLayoutAssets
    val isExpired: Boolean
    val vendorExpired: StateFlow<Boolean>? get() = null
    fun close()
}

internal expect fun requestNativeAd(
    placement: MaxPlacement,
    onEvent: (MaxAdEvent) -> Unit,
    onResult: (MaxNativeCreative?) -> Unit,
): () -> Unit
