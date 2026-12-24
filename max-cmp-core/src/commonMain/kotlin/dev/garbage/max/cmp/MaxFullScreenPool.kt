package dev.garbage.max.cmp

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * One logical placement across distinct MAX ad units. Each unit owns one native ready ad.
 * Use this only when your MAX setup already provides multiple units for the format.
 */
public class MaxFullScreenPool internal constructor(private val controllers: List<MaxFullScreenAd>) {
    /** Number of distinct ad units in this pool, including the primary placement. */
    public val capacity: Int get() = controllers.size
    // The primary placement and all additional units share a single engine.
    private val inventoryRevision = controllers.first().inventoryRevision

    // Capture on the caller's thread, then validate on the controller dispatcher
    // immediately before handing off to its own cancellation mechanism.
    @Volatile private var loadBatch = Any()

    /** Preloads all units concurrently. Results follow the input order, primary unit first. */
    public suspend fun preload(request: MaxFullScreenRequest = MaxFullScreenRequest()): List<MaxLoadState> = coroutineScope {
        val batch = loadBatch
        // Every unit belongs to the same SDK session. Take one inventory snapshot
        // for the entire pool before dispatching any individual request.
        val revision = inventoryRevision.value
        controllers.map { controller ->
            val generation = controller.loadGeneration
            async(controller.appOpenEnvironment.dispatcher) {
                if (batch !== loadBatch) MaxLoadState.Idle
                else controller.loadAtRevision(request, MaxLoadOrigin.Host, revision, generation)
            }
        }.awaitAll()
    }

    /** Counts fresh ads across units and reports the earliest known expiration. */
    public suspend fun availability(): MaxFullScreenAvailability {
        val revision = inventoryRevision.value
        val batch = loadBatch
        val cached = controllers.map { it.availability() }.filter { it.isReady }
        if (revision != inventoryRevision.value || batch !== loadBatch) return MaxFullScreenAvailability(0, null)
        return MaxFullScreenAvailability(cached.size, cached.mapNotNull { it.remainingLifetime }.minOrNull())
    }

    /** Presents the first ready unit in pool order. Use the callback overload for rewards. */
    public suspend fun show(options: MaxFullScreenShowOptions = MaxFullScreenShowOptions()): MaxShowResult =
        show(options) {}

    /** The selected controller retains this callback for this presentation, including late rewards. */
    public suspend fun show(
        options: MaxFullScreenShowOptions = MaxFullScreenShowOptions(),
        onReward: (MaxReward) -> Unit,
    ): MaxShowResult {
        val revision = inventoryRevision.value
        val batch = loadBatch
        for (controller in controllers) {
            val generation = controller.loadGeneration
            if (!controller.availability().isReady) continue
            if (batch !== loadBatch) break
            val result = controller.showAtRevision(options, onReward, revision, generation)
            if (result !is MaxShowResult.Unavailable || result.error.kind != MaxAdErrorKind.NotReady) return result
        }
        return MaxShowResult.Unavailable(MaxAdError(MaxAdErrorKind.NotReady, "No ready ad is available in this pool."))
    }

    /** Cancels pending loads and discards cached ads across the pool. */
    public suspend fun cancelPreload(): Unit = withContext(NonCancellable) {
        loadBatch = Any()
        controllers.forEach { it.cancelPreload() }
    }

    /** Releases every controller owned by the pool. */
    public suspend fun close(): Unit = withContext(NonCancellable) {
        loadBatch = Any()
        controllers.forEach { it.close() }
    }
}

/**
 * Opens one controller for [placement] and one for each of [additionalUnits]. IDs must be
 * distinct on the current platform. Use the same format for every unit and close the pool
 * when its owner ends. The pool loads only when [MaxFullScreenPool.preload] is called.
 */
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
