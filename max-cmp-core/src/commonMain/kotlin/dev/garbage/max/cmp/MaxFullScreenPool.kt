package dev.garbage.max.cmp

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * One logical placement across distinct MAX ad units. Each unit owns one native ready ad.
 * Use this only when your MAX setup already provides multiple units for the format.
 */
public class MaxFullScreenPool internal constructor(private val controllers: List<MaxFullScreenAd>) {
    public val capacity: Int get() = controllers.size

    public suspend fun preload(request: MaxFullScreenRequest = MaxFullScreenRequest()): List<MaxLoadState> =
        coroutineScope { controllers.map { async { it.load(request) } }.awaitAll() }

    public suspend fun availability(): MaxFullScreenAvailability {
        val cached = controllers.map { it.availability() }.filter { it.isReady }
        return MaxFullScreenAvailability(cached.size, cached.mapNotNull { it.remainingLifetime }.minOrNull())
    }

    public suspend fun show(options: MaxFullScreenShowOptions = MaxFullScreenShowOptions()): MaxShowResult {
        for (controller in controllers) {
            if (!controller.availability().isReady) continue
            val result = controller.show(options)
            if (result !is MaxShowResult.Unavailable || result.error.kind != MaxAdErrorKind.NotReady) return result
        }
        return MaxShowResult.Unavailable(MaxAdError(MaxAdErrorKind.NotReady, "No ready ad is available in this pool."))
    }

    public suspend fun cancelPreload() {
        controllers.forEach { it.cancelPreload() }
    }

    public suspend fun close() {
        controllers.forEach { it.close() }
    }
}

public suspend fun MaxAds.fullScreenPool(
    format: MaxFormat,
    placement: MaxPlacement,
    additionalUnits: List<MaxAdUnitIds>,
    policy: MaxPreloadPolicy = MaxPreloadPolicy.forFormat(format),
    retryBackoff: MaxRetryBackoff = MaxRetryBackoff(),
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxFullScreenPool {
    val units = listOf(placement.adUnitIds) + additionalUnits
    validateFullScreenPoolUnits(units, MaxAds::platformAdUnit)
    val opened = mutableListOf<MaxFullScreenAd>()
    try {
        for (unit in units) opened += fullScreen(format, placement.copy(adUnitIds = unit), policy, retryBackoff, onEvent)
        return MaxFullScreenPool(opened)
    } catch (failure: Exception) {
        withContext(NonCancellable) { opened.forEach { it.close() } }
        throw failure
    }
}

/** Resolve every entry before allocating controllers; the other platform has no bearing on this pool. */
internal fun validateFullScreenPoolUnits(units: List<MaxAdUnitIds>, resolve: (MaxAdUnitIds) -> String) {
    val resolved = units.map(resolve)
    require(resolved.distinct().size == resolved.size) {
        "Full-screen pool ad unit IDs must be distinct on the current platform."
    }
}
