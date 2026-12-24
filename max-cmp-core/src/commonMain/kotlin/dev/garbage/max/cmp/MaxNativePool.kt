package dev.garbage.max.cmp

import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

// Keep both the dispatch and its return inside the non-cancellable section. A cancelled
// owner must be able to release multiple resources in the same finally block.
internal suspend fun <T> CoroutineDispatcher.nativeCleanup(block: suspend () -> T): T =
    withContext(NonCancellable) { withContext(this@nativeCleanup) { block() } }

/**
 * Loading policy for a Native pool or feed session.
 *
 * [capacity] limits cached ads in a pool or inventory in one feed session. Both [capacity] and
 * [attempts] must be positive. The first request counts as an attempt. Retryable failures
 * wait for [retryDelay] and follow [retryBackoff] within the deadline for that creative.
 * [lifetime] bounds time in the cache. MAX may expire a creative earlier.
 */
public data class MaxNativePoolPolicy(
    public val capacity: Int = 3,
    public val lifetime: Duration = 1.hours,
    /** Total deadline per creative, including all attempts and backoff. */
    public val requestTimeout: Duration = 30.seconds,
    public val attempts: Int = 2,
    public val retryDelay: Duration = 2.seconds,
    public val loadTag: String? = null,
    public val retryBackoff: MaxRetryBackoff = MaxRetryBackoff(),
) {
    init {
        require(capacity >= 1)
        require(lifetime.isFinite() && lifetime.isPositive())
        require(requestTimeout.isFinite() && requestTimeout.isPositive())
        require(attempts >= 1)
        retryBackoff.validate(retryDelay)
    }
}

/**
 * Holds Native ads for one placement. After initialization and consent, call [preload] to
 * fill the cache, then [take] to transfer one ad to a view owner. Close the pool when the
 * screen ends. Each lease already taken has its own lifetime and requires separate cleanup.
 */
public class MaxNativePool internal constructor(
    placement: MaxPlacement,
    private val policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    private val onEvent: (MaxAdEvent) -> Unit,
    private val runtime: NativePoolRuntime,
) {
    public constructor(placement: MaxPlacement, policy: MaxNativePoolPolicy = MaxNativePoolPolicy(), onEvent: (MaxAdEvent) -> Unit = {}) :
        this(placement, policy, onEvent, DefaultNativePoolRuntime)

    private val placement = placement.copy(networkExtras = placement.networkExtras.toMap(), localExtras = placement.localExtras.snapshot())
    private class Cached(val lease: MaxNativeLease) {
        lateinit var expiry: Job
    }
    private val cacheScope = CoroutineScope(runtime.dispatcher)
    private val ready = ArrayDeque<Cached>()
    private val readyState = MutableStateFlow(0)
    /** Number of cached ads. A concurrent consumer can take the last ad before the next [take]. */
    public val readyCount: StateFlow<Int> = readyState.asStateFlow()
    private val requests = Mutex()
    private val generation = MutableStateFlow(0L)
    private var closed = false
    private var retryAllowed = true
    private var abandoned = false
    private var lastFailure: MaxAdError? = null
    private var pendingRoute: NativeLeaseEvents? = null
    internal fun stopRetrying() { abandoned = true; retryAllowed = false; pendingRoute?.onEvent = {} }
    private var cancelRequest: (() -> Unit)? = null
    private var loadSequence: Job? = null

    /**
     * Loads the difference between the target [count] and the current cache size, one ad at a time.
     * [count] must be between one and the configured capacity. A terminal failure ends this batch.
     *
     * @return Number of ads in the cache when this call finishes, including previously cached ads.
     */
    public suspend fun preload(count: Int = policy.capacity): Int = preload(count, MaxLoadOrigin.Host)

    internal suspend fun preload(count: Int, origin: MaxLoadOrigin): Int =
        preload(count, origin, generation.value, runtime.revision)

    // Capture both invalidation tokens on the calling dispatcher, before queueing on Main.
    private suspend fun preload(count: Int, origin: MaxLoadOrigin, requestedGeneration: Long, inventory: Long): Int = withContext(runtime.dispatcher) {
        require(count in 1..policy.capacity)
        requests.withLock {
            evictExpired()
            if (requestedGeneration != generation.value || inventory != runtime.revision) return@withLock ready.size
            retryAllowed = true
            abandoned = false
            if (closed || !runtime.allowed) return@withLock ready.size
            var inventoryWatcher: Job? = null
            try {
                coroutineScope {
                    val ownerJob = checkNotNull(currentCoroutineContext()[Job])
                    loadSequence = ownerJob
                    // Interrupt both a pending native request and backoff. A new account
                    // must not wait for an old account's entire timeout under the mutex.
                    inventoryWatcher = cacheScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        runtime.inventoryRevision.first { it != inventory }
                        ownerJob.cancel()
                    }
                    val tag = policy.loadTag ?: currentCoroutineContext()[MaxLoadTag]?.value
                    fun current() = !closed && requestedGeneration == generation.value && inventory == runtime.revision &&
                        runtime.allowed
                    // Expiry or a consumer taking a freshly loaded ad must not turn
                    // a single requested batch into an unbounded refill loop.
                    val missing = count - ready.size
                    for (index in 0 until missing) {
                        if (!current()) break
                        var loaded: NativeLoadedAd? = null
                        lastFailure = null
                        val completed = try { withTimeoutOrNull(policy.requestTimeout) {
                            var retryDelay = policy.retryDelay
                            for (attempt in 1..policy.attempts) {
                                if (!current() || attempt > 1 && !retryAllowed) break
                                loaded = loadOne(attempt, origin, tag, ::current) { ownerJob.isActive }
                                if (loaded != null || lastFailure?.isRetryableLoadFailure() != true || !retryAllowed || attempt == policy.attempts) break
                                delay(retryDelay)
                                retryDelay = minOf(retryDelay * policy.retryBackoff.multiplier, policy.retryBackoff.maximumDelay)
                            }
                            true
                        } == true } catch (cancelled: CancellationException) {
                            loaded?.creative?.close()
                            throw cancelled
                        }
                        if (!completed) {
                            loaded?.creative?.close()
                            loaded = null
                            lastFailure = MaxAdError(MaxAdErrorKind.Timeout, "MAX native load timed out, including retry delays.")
                        }
                        if (loaded == null && current()) {
                            lastFailure?.let { runtime.emit(MaxAdEvent.LoadFailed(placement.id, it), if (abandoned) ({}) else onEvent) }
                        }
                        val accepted = loaded ?: break
                        if (!current()) {
                            accepted.creative.close()
                            break
                        }
                        val lease = MaxNativeLease(accepted.creative, policy.lifetime, inventory, accepted.events)
                        lease.observeInventory(runtime)
                        cache(lease)
                        if (current()) accepted.loadedEvent?.let { runtime.emit(it, accepted.events.onEvent) }
                    }
                    ready.size
                }
            } catch (cancelled: CancellationException) {
                // Clear and account changes cancel the child sequence. Caller cancellation
                // (including its own timeout) must still propagate unchanged.
                currentCoroutineContext().ensureActive()
                if (requestedGeneration == generation.value && inventory == runtime.revision) throw cancelled
                evictExpired()
                ready.size
            } finally {
                inventoryWatcher?.cancel()
                loadSequence = null
            }
        }
    }

    /**
     * Removes the oldest usable ad without starting a load. Returns null if none is available
     * or requests are blocked. The caller must close the returned lease even if no view attaches.
     */
    public suspend fun take(): MaxNativeLease? {
        val requestedGeneration = generation.value
        val inventory = runtime.revision
        var acquired: MaxNativeLease? = null
        try {
            return withContext(runtime.dispatcher) {
                evictExpired()
                if (closed || !runtime.allowed || requestedGeneration != generation.value || inventory != runtime.revision) return@withContext null
                ready.removeFirstOrNull()?.let {
                    it.expiry.cancel()
                    acquired = it.lease
                    readyState.value = ready.size
                    it.lease
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { acquired?.close() }
            throw cancelled
        }
    }

    /** Cancels pending loads and retry delays, then releases cached ads. The pool can be refilled. */
    public suspend fun clear(): Unit = runtime.dispatcher.nativeCleanup {
        generation.value++
        cancelRequest?.invoke()
        loadSequence?.cancel()
        releaseReady()
    }

    /** Cancels pending work and permanently closes the pool. Leases already taken remain with their owners. */
    public suspend fun close(): Unit = runtime.dispatcher.nativeCleanup {
        closed = true
        generation.value++
        cancelRequest?.invoke()
        loadSequence?.cancel()
        releaseReady()
        cacheScope.cancel()
    }

    private suspend fun loadOne(
        attempt: Int, origin: MaxLoadOrigin, tag: String?, current: () -> Boolean,
        ownerActive: () -> Boolean,
    ): NativeLoadedAd? {
        val trace = try {
            runtime.start(placement, attempt, origin, tag)
        } catch (missing: MissingMaxAdUnitId) {
            retryAllowed = false
            lastFailure = missing.toAdError()
            return null
        }
        val route = NativeLeaseEvents(onEvent)
        pendingRoute = route
        var outcome: MaxLoadResult = MaxLoadResult.Cancelled
        var loadError: MaxAdError? = null
        var loadedEvent: MaxAdEvent.Loaded? = null
        var loadedAd: MaxAdInfo? = null
        val started = TimeSource.Monotonic.markNow()
        fun measure(outcome: MaxLoadOutcome) {
            runtime.measure(MaxLoadMeasurement(
                placement.id, MaxFormat.Native, attempt, started.elapsedNow().inWholeMilliseconds, outcome,
            ))
        }
        var cancel: (() -> Unit)? = null
        var nativeCancelled = false
        fun cancelNative() {
            if (!nativeCancelled) {
                nativeCancelled = true
                cancel?.invoke()
            }
        }
        var receivedCallback = false
        var cancelledByOwner = false
        return try {
            // Telemetry observers may synchronously change the account or revoke consent.
            if (!current()) {
                outcome = MaxLoadResult.Discarded
                return null
            }
            currentCoroutineContext().ensureActive()
            val eventRuntime = runtime
            val result = suspendCancellableCoroutine<MaxNativeCreative?> { continuation ->
                    var awaiting: kotlinx.coroutines.CancellableContinuation<MaxNativeCreative?>? = continuation
                    cancel = runtime.request(placement, { event ->
                        route.record(event)
                        when (event) {
                            is MaxAdEvent.LoadFailed -> loadError = event.error
                            // MAX reports this before the result has passed the inventory check.
                            is MaxAdEvent.Loaded -> loadedEvent = event
                            else -> eventRuntime.emit(event, route.onEvent)
                        }
                    }) { creative ->
                        receivedCallback = true
                        val pending = awaiting
                        awaiting = null
                        if (pending != null && pending.isActive) {
                            pending.resume(creative) { _, undelivered, _ -> undelivered?.close() }
                        } else {
                            creative?.close()
                        }
                    }
                    cancelRequest = {
                        cancelledByOwner = true
                        awaiting = null
                        cancelNative()
                        if (continuation.isActive) continuation.resume(null)
                    }
            }
            lastFailure = loadError
            if (!cancelledByOwner) measure(when {
                result != null -> MaxLoadOutcome.Loaded
                receivedCallback -> MaxLoadOutcome.NoFillOrFailed
                else -> MaxLoadOutcome.TimedOut
            })
            loadedAd = result?.info?.ad
            outcome = when {
                cancelledByOwner -> MaxLoadResult.Cancelled
                result != null && (!current() || result.isExpired || result.vendorExpired?.value == true) -> MaxLoadResult.Discarded
                result != null -> MaxLoadResult.Loaded
                receivedCallback -> loadError?.toLoadResult() ?: MaxLoadResult.Discarded
                else -> MaxLoadResult.TimedOut
            }
            if (outcome == MaxLoadResult.Discarded) {
                result?.close()
                null
            } else result?.let { NativeLoadedAd(it, route, loadedEvent) }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            if (ownerActive()) {
                outcome = MaxLoadResult.TimedOut
                measure(MaxLoadOutcome.TimedOut)
            }
            throw timeout
        } catch (cancelled: CancellationException) {
            if (receivedCallback && !current() && !cancelledByOwner) outcome = MaxLoadResult.Discarded
            throw cancelled
        } catch (_: Exception) {
            measure(MaxLoadOutcome.NoFillOrFailed)
            val error = MaxAdError(MaxAdErrorKind.Load, "MAX could not start loading a native ad.")
            outcome = error.toLoadResult()
            lastFailure = error
            null
        } finally {
            runtime.finish(trace, outcome, loadedAd.takeIf { outcome == MaxLoadResult.Loaded })
            if (!receivedCallback) cancelNative()
            cancelRequest = null
            pendingRoute = null
        }
    }

    private fun cache(lease: MaxNativeLease) {
        val entry = Cached(lease)
        entry.expiry = cacheScope.launch(start = CoroutineStart.LAZY) {
            val expired = withTimeoutOrNull(lease.remainingLifetime) {
                combine(runtime.inventoryRevision, lease.creative.vendorExpired ?: flowOf(false)) { revision, vendorExpired ->
                    !lease.isCurrent(revision) || vendorExpired
                }.first { it }
            }
            if (ready.remove(entry)) {
                if (expired == null) runtime.expire(placement.id)
                lease.destroy()
                readyState.value = ready.size
            }
        }
        ready.addLast(entry)
        entry.expiry.start()
        readyState.value = ready.size
    }

    private fun evictExpired() {
        val iterator = ready.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val lease = entry.lease
            if (lease.expiredAt(runtime.revision)) {
                iterator.remove()
                entry.expiry.cancel()
                if (lease.remainingLifetime == Duration.ZERO) runtime.expire(placement.id)
                lease.destroy()
            }
        }
        readyState.value = ready.size
    }

    private fun releaseReady() {
        while (ready.isNotEmpty()) {
            val entry = ready.removeFirst()
            entry.expiry.cancel()
            entry.lease.destroy()
        }
        readyState.value = 0
    }

}

// The native listener survives transfers between sessions. Keep the originating
// pool and its host callback out of that listener's capture list.
private fun NativePoolRuntime.emit(event: MaxAdEvent, listener: (MaxAdEvent) -> Unit) {
    if (event is MaxAdEvent.Expired) expire(event.placementId)
    this.event(event)
    runMaxSafely("Native event listener failed.") { listener(event) }
}

/**
 * Exclusive access to one Native creative. Never share a lease across simultaneous views.
 * Close leases from [MaxNativePool.take] when finished. Return feed reservations to their
 * session with [MaxNativeFeedSession.release] so the session can apply its retention policy.
 */
public class MaxNativeLease internal constructor(
    internal val creative: MaxNativeCreative,
    private val lifetime: Duration,
    private val inventory: Long,
    private val events: NativeLeaseEvents? = null,
    private val loadedAt: TimeMark = TimeSource.Monotonic.markNow(),
) {
    private var runtime: NativePoolRuntime? = null
    internal fun observeInventory(runtime: NativePoolRuntime) { this.runtime = runtime }

    internal val nativeSize = MutableStateFlow<dev.garbage.max.cmp.nativead.MaxNativeLayoutMeasurement?>(null)
    internal fun reportNativeSize(width: Double, height: Double) {
        if (!closed) nativeSize.value = dev.garbage.max.cmp.nativead.MaxNativeLayoutMeasurement(width, height)
    }
    private var attached = false
    internal val claimed: Boolean get() = attached
    internal val reuseInvalidation: StateFlow<Boolean>? get() = events?.used
    internal val reusable: Boolean get() = !attached && !closed && events?.used?.value != true && loadedAt.elapsedNow() < lifetime * 0.75
    internal var retainPlatformView: Boolean = false
    internal var boundPlatformView: Any? = null
    internal var boundLayout: Any? = null
    internal var platformBindingActive: Boolean = false
    internal var onPlatformReleased: (() -> Unit)? = null
    internal var watchHost: ((suspend () -> Unit) -> Job)? = null
    private var hostLifetime: Job? = null

    /** Keep a retained view only while its original host is alive, even after leaving composition. */
    @MaxPlatformViewApi
    public fun observeHostDestruction(awaitDestruction: suspend () -> Unit) {
        hostLifetime?.cancel()
        hostLifetime = watchHost?.invoke(awaitDestruction)
    }

    internal fun forgetHost() {
        hostLifetime?.cancel()
        hostLifetime = null
        watchHost = null
    }

    internal fun claimPlatformBinding(
        layout: Any,
        revision: Long = MaxAds.adInventoryRevision.value,
        compatibleHost: Boolean = true,
    ): Boolean {
        if (platformBindingActive || closed) return false
        if (boundPlatformView == null && !claim(revision)) return false
        val layoutKey = (layout as? MaxNativeAdLayout)?.root ?: layout
        if (boundPlatformView != null && (!compatibleHost || expiredAt(revision) || boundLayout != layoutKey)) {
            reportRenderResult(MaxAdError(MaxAdErrorKind.NotReady, "The retained ad is unavailable for this layout."))
            destroy()
            return false
        }
        boundLayout = layoutKey
        platformBindingActive = true
        return true
    }

    internal fun releasePlatformBinding() {
        platformBindingActive = false
        if (renderResult != null) {
            reportRenderResult(MaxAdError(MaxAdErrorKind.NotReady, "The native view detached before it could attach."))
        }
        if (!retainPlatformView || closed) destroy() else onPlatformReleased?.invoke()
    }
    internal fun routeEventsTo(onEvent: (MaxAdEvent) -> Unit) { events?.onEvent = onEvent }
    internal var renderResult: ((MaxAdError?) -> Unit)? = null
    private var closed = false
    private val destroyed = MutableStateFlow(false)
    public val info: MaxNativeInfo get() = creative.info
    /** Check on the main thread before mounting a previously acquired lease. */
    public fun isCurrent(inventoryRevision: Long = MaxAds.adInventoryRevision.value): Boolean {
        val source = runtime
        return !closed && inventory == inventoryRevision && (source == null || source.allowed && source.revision == inventory) &&
            creative.vendorExpired?.value != true && !creative.isExpired
    }

    /** Wait until the native SDK expires the creative or its owner destroys it. */
    @MaxPlatformViewApi
    public suspend fun awaitVendorExpiration() {
        if (!closed && !creative.isExpired) {
            combine(destroyed, creative.vendorExpired ?: flowOf(false)) { gone, expired -> gone || expired }.first { it }
        }
    }
    internal val remainingReuseLifetime: Duration get() = (lifetime * 0.75 - loadedAt.elapsedNow()).coerceAtLeast(Duration.ZERO)
    internal val remainingLifetime: Duration get() = (lifetime - loadedAt.elapsedNow()).coerceAtLeast(Duration.ZERO)
    internal fun expiredAt(inventoryRevision: Long): Boolean =
        !isCurrent(inventoryRevision) || loadedAt.elapsedNow() >= lifetime

    /** Releases the native ad on the platform UI thread. Safe to call again after cleanup. */
    public suspend fun close(): Unit = Dispatchers.Main.immediate.nativeCleanup { destroy() }

    internal fun claim(revision: Long = MaxAds.adInventoryRevision.value): Boolean {
        if (attached || closed) return false
        if (expiredAt(revision)) {
            reportRenderResult(MaxAdError(MaxAdErrorKind.NotReady, "The native ad expired before attachment."))
            destroy()
            return false
        }
        attached = true
        return true
    }

    internal fun reportRenderResult(error: MaxAdError? = null) {
        val listener = renderResult
        renderResult = null
        if (error == null && expiredAt(inventory)) {
            listener?.invoke(MaxAdError(MaxAdErrorKind.NotReady, "Native inventory changed before attachment."))
            destroy()
        } else listener?.invoke(error)
    }

    internal fun destroy() {
        if (closed) return
        closed = true
        runtime = null
        forgetHost()
        renderResult = null
        routeEventsTo {}
        onPlatformReleased = null
        boundPlatformView = null
        boundLayout = null
        nativeSize.value = null
        platformBindingActive = false
        try {
            creative.close()
        } finally {
            destroyed.value = true
        }
    }
}

private data class NativeLoadedAd(
    val creative: MaxNativeCreative,
    val events: NativeLeaseEvents,
    val loadedEvent: MaxAdEvent.Loaded?,
)
internal class NativeLeaseEvents(var onEvent: (MaxAdEvent) -> Unit) {
    val used = MutableStateFlow(false)
    fun record(event: MaxAdEvent) {
        if (event is MaxAdEvent.Displayed || event is MaxAdEvent.Clicked || event is MaxAdEvent.Paid ||
            event is MaxAdEvent.Expanded || event is MaxAdEvent.Collapsed) used.value = true
    }
}

/** Native request and telemetry port; the pool owns timeout, cancellation and event routing. */
internal interface NativePoolRuntime {
    val dispatcher: kotlinx.coroutines.CoroutineDispatcher
    val allowed: Boolean
    val inventoryRevision: StateFlow<Long>
    val revision: Long get() = inventoryRevision.value
    fun request(placement: MaxPlacement, onEvent: (MaxAdEvent) -> Unit, onResult: (MaxNativeCreative?) -> Unit): () -> Unit
    fun start(placement: MaxPlacement, attempt: Int, origin: MaxLoadOrigin, tag: String?): MaxLoadTrace?
    fun finish(trace: MaxLoadTrace?, outcome: MaxLoadResult, ad: MaxAdInfo?)
    fun measure(measurement: MaxLoadMeasurement)
    fun event(event: MaxAdEvent)
    fun expire(placementId: String)
}

internal fun nativeInventoryAllowed(permission: StateFlow<Boolean>, changing: Boolean): Boolean =
    !changing && permission.value

@OptIn(MaxPlatformViewApi::class)
private object DefaultNativePoolRuntime : NativePoolRuntime {
    override val dispatcher get() = Dispatchers.Main.immediate
    override val allowed get() = nativeInventoryAllowed(MaxAds.canRequestAds, MaxAds.inventoryChanging)
    override val inventoryRevision get() = MaxAds.adInventoryRevision
    override fun request(placement: MaxPlacement, onEvent: (MaxAdEvent) -> Unit, onResult: (MaxNativeCreative?) -> Unit) =
        requestNativeAd(placement, onEvent, onResult)
    override fun start(placement: MaxPlacement, attempt: Int, origin: MaxLoadOrigin, tag: String?) =
        MaxAds.startLoad(placement.id, MaxFormat.Native, attempt, origin, MaxAds.platformAdUnit(placement.adUnitIds), tag)
    override fun finish(trace: MaxLoadTrace?, outcome: MaxLoadResult, ad: MaxAdInfo?) { trace?.let { MaxAds.finishLoad(it, outcome, ad) } }
    override fun measure(measurement: MaxLoadMeasurement) = MaxAds.reportLoadMeasurement(measurement)
    override fun event(event: MaxAdEvent) = MaxAds.reportPlatformEvent(event)
    override fun expire(placementId: String) = MaxAds.expireInventory(placementId, MaxFormat.Native)
}
