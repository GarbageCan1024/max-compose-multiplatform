package dev.garbage.max.cmp

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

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

/** Owns prefetched native ads. A taken lease can attach to one native view and must be closed. */
public class MaxNativePool internal constructor(
    placement: MaxPlacement,
    private val policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    private val onEvent: (MaxAdEvent) -> Unit,
    private val runtime: NativePoolRuntime,
) {
    public constructor(placement: MaxPlacement, policy: MaxNativePoolPolicy = MaxNativePoolPolicy(), onEvent: (MaxAdEvent) -> Unit = {}) :
        this(placement, policy, onEvent, DefaultNativePoolRuntime)

    private val placement = placement.copy(networkExtras = placement.networkExtras.toMap(), localExtras = placement.localExtras.snapshot())
    private val ready = ArrayDeque<MaxNativeLease>()
    private val readyState = MutableStateFlow(0)
    public val readyCount: StateFlow<Int> = readyState.asStateFlow()
    private val requests = Mutex()
    private var generation = 0
    private var closed = false
    private var retryAllowed = true
    private var abandoned = false
    private var lastFailure: MaxAdError? = null
    private var pendingRoute: NativeLeaseEvents? = null
    internal fun stopRetrying() { abandoned = true; retryAllowed = false; pendingRoute?.onEvent = {} }
    private var cancelRequest: (() -> Unit)? = null
    private var loadSequence: Job? = null

    /** Fills up to [count] in FIFO order and respects the configured capacity and timeout. */
    public suspend fun preload(count: Int = policy.capacity): Int = preload(count, MaxLoadOrigin.Host)

    internal suspend fun preload(count: Int, origin: MaxLoadOrigin): Int = withContext(runtime.dispatcher) {
        require(count in 1..policy.capacity)
        val requestedGeneration = generation
        requests.withLock {
            if (requestedGeneration != generation) return@withLock ready.size
            retryAllowed = true
            abandoned = false
            evictExpired()
            if (closed || !runtime.allowed) return@withLock ready.size
            try {
                coroutineScope {
                    loadSequence = currentCoroutineContext()[Job]
                    val tag = policy.loadTag ?: currentCoroutineContext()[MaxLoadTag]?.value
                    val revision = generation
                    val inventory = runtime.revision
                    fun current() = !closed && revision == generation && inventory == runtime.revision &&
                        runtime.allowed
                    val ownerJob = currentCoroutineContext()[kotlinx.coroutines.Job]
                    while (ready.size < count && current()) {
                        var loaded: NativeLoadedAd? = null
                        lastFailure = null
                        val completed = try { withTimeoutOrNull(policy.requestTimeout) {
                            var retryDelay = policy.retryDelay
                            for (attempt in 1..policy.attempts) {
                                if (!current() || attempt > 1 && !retryAllowed) break
                                loaded = loadOne(attempt, origin, tag, ::current) { ownerJob?.isActive != false }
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
                            lastFailure?.let { emit(MaxAdEvent.LoadFailed(placement.id, it), if (abandoned) ({}) else onEvent) }
                        }
                        val accepted = loaded ?: break
                        if (!current()) {
                            accepted.creative.close()
                            break
                        }
                        ready.addLast(MaxNativeLease(accepted.creative, policy.lifetime, inventory, accepted.events))
                        readyState.value = ready.size
                    }
                    ready.size
                }
            } catch (cancelled: CancellationException) {
                // Explicit clear cancels our child sequence, not the caller. Caller cancellation
                // (including its own timeout) must still propagate unchanged.
                currentCoroutineContext().ensureActive()
                if (requestedGeneration == generation) throw cancelled
                ready.size
            } finally {
                loadSequence = null
            }
        }
    }

    public suspend fun take(): MaxNativeLease? {
        var acquired: MaxNativeLease? = null
        try {
            return withContext(runtime.dispatcher) {
                evictExpired()
                if (closed || !runtime.allowed) return@withContext null
                ready.removeFirstOrNull().also {
                    acquired = it
                    readyState.value = ready.size
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { acquired?.close() }
            throw cancelled
        }
    }

    public suspend fun clear(): Unit = withContext(runtime.dispatcher) {
        generation++
        cancelRequest?.invoke()
        loadSequence?.cancel()
        releaseReady()
    }

    public suspend fun close(): Unit = withContext(runtime.dispatcher) {
        closed = true
        generation++
        cancelRequest?.invoke()
        loadSequence?.cancel()
        releaseReady()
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
            val result = suspendCancellableCoroutine<MaxNativeCreative?> { continuation ->
                    cancel = runtime.request(placement, { event ->
                        route.record(event)
                        if (event is MaxAdEvent.LoadFailed) loadError = event.error
                        else emit(event, route.onEvent)
                    }) { creative ->
                        receivedCallback = true
                        if (continuation.isActive) {
                            continuation.resume(creative) { _, undelivered, _ -> undelivered?.close() }
                        } else {
                            creative?.close()
                        }
                    }
                    cancelRequest = {
                        cancelledByOwner = true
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
                result != null && !current() -> MaxLoadResult.Discarded
                result != null -> MaxLoadResult.Loaded
                receivedCallback -> loadError?.toLoadResult() ?: MaxLoadResult.Discarded
                else -> MaxLoadResult.TimedOut
            }
            result?.let { NativeLoadedAd(it, route) }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            if (ownerActive()) {
                outcome = MaxLoadResult.TimedOut
                measure(MaxLoadOutcome.TimedOut)
            }
            throw timeout
        } catch (cancelled: CancellationException) {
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

    private fun evictExpired() {
        val iterator = ready.iterator()
        while (iterator.hasNext()) {
            val lease = iterator.next()
            if (lease.expiredAt(runtime.revision)) {
                iterator.remove()
                if (lease.remainingLifetime == Duration.ZERO) runtime.expire(placement.id)
                lease.destroy()
            }
        }
        readyState.value = ready.size
    }

    private fun releaseReady() {
        while (ready.isNotEmpty()) ready.removeFirst().destroy()
        readyState.value = 0
    }

    @OptIn(MaxPlatformViewApi::class)
    private fun emit(event: MaxAdEvent, listener: (MaxAdEvent) -> Unit) {
        if (event is MaxAdEvent.Expired) runtime.expire(event.placementId)
        runtime.event(event)
        runCatching { listener(event) }
    }
}

public class MaxNativeLease internal constructor(
    internal val creative: MaxNativeCreative,
    private val lifetime: Duration,
    private val inventory: Long,
    private val events: NativeLeaseEvents? = null,
    private val loadedAt: TimeMark = TimeSource.Monotonic.markNow(),
) {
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

    internal fun claimPlatformBinding(layout: Any, revision: Long = MaxAds.adInventoryRevision.value): Boolean {
        if (platformBindingActive || closed) return false
        if (boundPlatformView == null && !claim(revision)) return false
        if (boundPlatformView != null && (expiredAt(revision) || boundLayout != layout)) {
            reportRenderResult(MaxAdError(MaxAdErrorKind.NotReady, "The retained ad is unavailable for this layout."))
            destroy()
            return false
        }
        boundLayout = layout
        platformBindingActive = true
        return true
    }

    internal fun releasePlatformBinding() {
        platformBindingActive = false
        if (renderResult != null && retainPlatformView) {
            reportRenderResult(MaxAdError(MaxAdErrorKind.Display, "The native view detached before it could attach."))
        }
        if (!retainPlatformView || closed) destroy() else onPlatformReleased?.invoke()
    }
    internal fun routeEventsTo(onEvent: (MaxAdEvent) -> Unit) { events?.onEvent = onEvent }
    internal var renderResult: ((MaxAdError?) -> Unit)? = null
    private var closed = false
    public val info: MaxNativeInfo get() = creative.info
    /** Check on the main thread before mounting a previously acquired lease. */
    public fun isCurrent(inventoryRevision: Long = MaxAds.adInventoryRevision.value): Boolean = !closed && inventory == inventoryRevision
    internal val remainingReuseLifetime: Duration get() = (lifetime * 0.75 - loadedAt.elapsedNow()).coerceAtLeast(Duration.ZERO)
    internal val remainingLifetime: Duration get() = (lifetime - loadedAt.elapsedNow()).coerceAtLeast(Duration.ZERO)
    internal fun expiredAt(inventoryRevision: Long): Boolean =
        !isCurrent(inventoryRevision) || creative.isExpired || loadedAt.elapsedNow() >= lifetime

    /** Releases the native ad on the platform UI thread. */
    public suspend fun close(): Unit = withContext(Dispatchers.Main.immediate) { destroy() }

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
        listener?.invoke(error)
    }

    internal fun destroy() {
        if (closed) return
        closed = true
        renderResult = null
        onPlatformReleased = null
        boundPlatformView = null
        boundLayout = null
        nativeSize.value = null
        platformBindingActive = false
        creative.close()
    }
}

private data class NativeLoadedAd(val creative: MaxNativeCreative, val events: NativeLeaseEvents)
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
    val revision: Long
    fun request(placement: MaxPlacement, onEvent: (MaxAdEvent) -> Unit, onResult: (MaxNativeCreative?) -> Unit): () -> Unit
    fun start(placement: MaxPlacement, attempt: Int, origin: MaxLoadOrigin, tag: String?): MaxLoadTrace?
    fun finish(trace: MaxLoadTrace?, outcome: MaxLoadResult, ad: MaxAdInfo?)
    fun measure(measurement: MaxLoadMeasurement)
    fun event(event: MaxAdEvent)
    fun expire(placementId: String)
}

@OptIn(MaxPlatformViewApi::class)
private object DefaultNativePoolRuntime : NativePoolRuntime {
    override val dispatcher get() = Dispatchers.Main.immediate
    override val allowed get() = MaxAds.canRequestAds.value
    override val revision get() = MaxAds.adInventoryRevision.value
    override fun request(placement: MaxPlacement, onEvent: (MaxAdEvent) -> Unit, onResult: (MaxNativeCreative?) -> Unit) =
        requestNativeAd(placement, onEvent, onResult)
    override fun start(placement: MaxPlacement, attempt: Int, origin: MaxLoadOrigin, tag: String?) =
        MaxAds.startLoad(placement.id, MaxFormat.Native, attempt, origin, MaxAds.platformAdUnit(placement.adUnitIds), tag)
    override fun finish(trace: MaxLoadTrace?, outcome: MaxLoadResult, ad: MaxAdInfo?) { trace?.let { MaxAds.finishLoad(it, outcome, ad) } }
    override fun measure(measurement: MaxLoadMeasurement) = MaxAds.reportLoadMeasurement(measurement)
    override fun event(event: MaxAdEvent) = MaxAds.reportPlatformEvent(event)
    override fun expire(placementId: String) = MaxAds.expireInventory(placementId, MaxFormat.Native)
}
