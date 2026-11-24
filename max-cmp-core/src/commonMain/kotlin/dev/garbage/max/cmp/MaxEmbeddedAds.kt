package dev.garbage.max.cmp

import dev.garbage.max.cmp.nativead.NativeLayoutAssets
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

public sealed interface MaxBannerSize {
    public data object Standard : MaxBannerSize
    public data object MediumRectangle : MaxBannerSize
    public data object AnchoredAdaptive : MaxBannerSize
    public data class InlineAdaptive(public val maximumHeightDp: Int = 90) : MaxBannerSize {
        init {
            require(maximumHeightDp >= 32)
        }
    }
}

public enum class MaxBannerRefresh { Automatic, Manual }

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

public enum class MaxNativeLayout { Compact, Card }

public data class MaxNativeInfo(
    public val ad: MaxAdInfo,
    public val title: String?,
    public val advertiser: String?,
    public val body: String?,
    public val callToAction: String?,
    public val starRating: Double?,
    public val mediaAspectRatio: Double?,
)

@MaxPlatformViewApi
public interface MaxEmbeddedView<T> {
    public val view: T
    public fun setVisible(visible: Boolean)
    public fun refresh()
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
