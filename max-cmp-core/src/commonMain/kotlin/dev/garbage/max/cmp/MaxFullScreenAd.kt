package dev.garbage.max.cmp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

public class MaxFullScreenAd internal constructor(
    private val engine: MaxEngine,
    private val platform: MaxPlatform,
    public val requestedFormat: MaxFormat,
    private val format: MaxFormat,
    private val unitId: String,
    private val placement: MaxPlacement,
    private val policy: MaxPreloadPolicy,
    private val onEvent: (MaxAdEvent) -> Unit,
    private val retryBackoff: MaxRetryBackoff,
    private val release: () -> Unit,
) : MaxFullScreenControl {
    private val loadState = MutableStateFlow<MaxLoadState>(MaxLoadState.Idle)
    override val state: StateFlow<MaxLoadState> = loadState.asStateFlow()
    private val eventStream = MutableSharedFlow<MaxAdEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<MaxAdEvent> = eventStream.asSharedFlow()
    internal val placementId get() = placement.id
    public val appOpenEnvironment: MaxAppOpenEnvironment = object : MaxAppOpenEnvironment {
        override val dispatcher get() = engine.dispatcher
        override val foreground get() = platform.foreground
        override val initialization get() = engine.state.value
        override val requestPermission get() = engine.canRequestAds
        override val anotherAdShowing get() = engine.showing != null
        override val clickSequence get() = engine.clickSequence
    }
    private var source: MaxFullScreenDriver? = null
    private var sourceGeneration = 0
    private var expiryJob: Job? = null
    private var impression: Impression? = null
    private var invalidatedWhilePresenting = false
    private var loadedAt: TimeMark? = null
    private var loadJob: Job? = null
    private var loading: CompletableDeferred<MaxLoadState>? = null
    private var response: CompletableDeferred<MaxLoadState>? = null
    private var presentation: CompletableDeferred<MaxShowResult>? = null
    private var reward: MaxReward? = null
    private var closeRequested = false
    private var loadGeneration = 0
    private val retained = mutableMapOf<Impression, MaxFullScreenDriver>()
    private var released = false
    private val lifetime = policy.lifetime ?: checkNotNull(MaxPreloadPolicy.forFormat(format).lifetime)
    private var currentRequest = MaxFullScreenRequest()

    override suspend fun availability(): MaxFullScreenAvailability = withContext(engine.dispatcher) {
        val ready = state.value is MaxLoadState.Ready && isFresh()
        MaxFullScreenAvailability(
            if (ready) 1 else 0,
            if (ready) loadedAt?.let { lifetime - it.elapsedNow() } else null,
        )
    }

    /** Returns when the shared preload finishes. Cancelling a waiter leaves other callers attached. */
    override suspend fun load(): MaxLoadState = load(MaxFullScreenRequest())

    override suspend fun load(request: MaxFullScreenRequest): MaxLoadState = load(request, MaxLoadOrigin.Host)

    override suspend fun load(request: MaxFullScreenRequest, origin: MaxLoadOrigin): MaxLoadState = withContext(engine.dispatcher) {
        val snapshot = request.copy(
            networkExtras = request.networkExtras.toMap(),
            localExtras = request.localExtras.snapshot(),
            tag = request.tag ?: currentCoroutineContext()[MaxLoadTag]?.value,
        )
        val requestedGeneration = loadGeneration
        while (loading != null) {
            val pending = checkNotNull(loading)
            if (currentRequest.sameConfiguration(snapshot)) return@withContext pending.await()
            pending.await()
            if (requestedGeneration != loadGeneration) return@withContext state.value
        }
        if (closeRequested) return@withContext MaxLoadState.Closed
        retireEligibleCallbacks()
        if (!engine.canLoad) return@withContext MaxLoadState.Failed(
            MaxAdError(MaxAdErrorKind.NotInitialized, "Initialize MAX and complete the required consent flow."),
        )
        val current = state.value
        if (current is MaxLoadState.Showing ||
            current is MaxLoadState.Ready && currentRequest.sameConfiguration(snapshot) && isFresh()
        ) return@withContext current
        currentRequest = snapshot

        val result = CompletableDeferred<MaxLoadState>()
        loading = result
        loadJob = engine.scope.launch {
            val finalState = loadWithRetries(snapshot, origin)
            if (loading === result) {
                loading = null
                loadState.value = finalState
                result.complete(finalState)
                when (finalState) {
                    is MaxLoadState.Ready -> dispatch(MaxAdEvent.Loaded(placement.id, finalState.ad))
                    is MaxLoadState.Failed -> dispatch(MaxAdEvent.LoadFailed(placement.id, finalState.error))
                    else -> Unit
                }
            }
        }
        result.await()
    }

    /** One deadline covers every request and retry delay; retained presentations have their own clocks. */
    private suspend fun loadWithRetries(request: MaxFullScreenRequest, origin: MaxLoadOrigin): MaxLoadState {
        loadState.value = MaxLoadState.Loading
        if (closeRequested) return MaxLoadState.Closed
        var attempt = 0
        var trace: MaxLoadTrace? = null
        var startedAt: TimeMark? = null
        fun finish(state: MaxLoadState) {
            trace?.let {
                engine.finishLoad(it, when (state) {
                    is MaxLoadState.Ready -> MaxLoadResult.Loaded
                    is MaxLoadState.Failed -> state.error.toLoadResult()
                    else -> MaxLoadResult.Discarded
                }, (state as? MaxLoadState.Ready)?.ad)
            }
            startedAt?.let {
                engine.measure(MaxLoadMeasurement(placement.id, requestedFormat, attempt,
                    it.elapsedNow().inWholeMilliseconds, when {
                        state is MaxLoadState.Ready -> MaxLoadOutcome.Loaded
                        state is MaxLoadState.Failed && state.error.kind == MaxAdErrorKind.Timeout -> MaxLoadOutcome.TimedOut
                        else -> MaxLoadOutcome.NoFillOrFailed
                    }))
            }
            trace = null
            startedAt = null
        }
        suspend fun attempts(): MaxLoadState {
            var retryDelay = policy.retryDelay
            while (true) {
                attempt++
                startedAt = TimeSource.Monotonic.markNow()
                trace = engine.startLoad(placement.id, requestedFormat, attempt, origin, request.tag, unitId)
                val state = loadOnce(request)
                finish(state)
                if (state !is MaxLoadState.Failed || !state.error.isRetryableLoadFailure() ||
                    attempt >= policy.attempts || !engine.canLoad || closeRequested
                ) {
                    if (state is MaxLoadState.Failed) discardSource()
                    return state
                }
                delay(retryDelay)
                retryDelay = minOf(retryDelay * retryBackoff.multiplier, retryBackoff.maximumDelay)
            }
        }
        return try {
            withTimeoutOrNull(policy.loadTimeout) { attempts() } ?: run {
                val error = MaxAdError(MaxAdErrorKind.Timeout, "MAX ad load timed out, including retry delays.")
                val state = MaxLoadState.Failed(error)
                finish(state)
                discardSource()
                state
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            trace?.let { engine.finishLoad(it, MaxLoadResult.Cancelled) }
            throw cancelled
        }
    }

    private suspend fun loadOnce(request: MaxFullScreenRequest): MaxLoadState {
        loadState.value = MaxLoadState.Loading
        if (closeRequested) return MaxLoadState.Closed
        discardSource()
        val result = CompletableDeferred<MaxLoadState>()
        response = result
        val generation = sourceGeneration
        try {
            val delivery = Impression()
            impression = delivery
            source = platform.fullscreen(
                format, unitId, placement.copy(
                    networkExtras = placement.networkExtras + request.networkExtras,
                    localExtras = placement.localExtras + request.localExtras,
                ),
                onEvent = { event ->
                    engine.scope.launch {
                        when {
                            event is MaxAdEvent.Paid -> {
                                if (delivery.acceptRevenue && !delivery.paid) {
                                    delivery.paid = true
                                    dispatch(event)
                                    settleLateCallbacks(delivery)
                                }
                            }
                            event is MaxAdEvent.RewardEarned -> {
                                if (delivery.acceptRevenue && !delivery.rewarded && format == MaxFormat.Rewarded) {
                                    delivery.rewarded = true
                                    if (sourceGeneration == generation) {
                                        if (presentation != null) reward = event.reward
                                    }
                                    val onReward = delivery.onReward
                                    delivery.onReward = null
                                    runCatching { onReward?.invoke(event.reward) }
                                    dispatch(event)
                                    settleLateCallbacks(delivery)
                                }
                            }
                            sourceGeneration == generation -> receive(event)
                        }
                    }
                },
                onRequest = { id ->
                    engine.scope.launch {
                        if (sourceGeneration == generation) engine.request(MaxAdRequest(placement.id, requestedFormat, id))
                    }
                },
                onReloadExpired = { ad ->
                    engine.scope.launch { if (sourceGeneration == generation) reloadExpired(ad) }
                },
            )
            source?.load()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            receive(MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Load, "MAX could not start loading.")))
        }
        return result.await()
    }

    /** Cancels the shared preload for this controller and releases any cached creative. */
    override suspend fun cancelPreload(): Unit = withContext(engine.dispatcher) {
        if (!closeRequested) {
            if (presentation == null) cancelLoading(MaxLoadState.Idle)
            else {
                loadGeneration++
                invalidatedWhilePresenting = true
                retained.keys.toList().forEach(::releaseRetained)
            }
        }
    }

    override suspend fun show(): MaxShowResult = show(MaxFullScreenShowOptions())

    public suspend fun show(options: MaxFullScreenShowOptions): MaxShowResult = show(options) {}

    override suspend fun show(
        options: MaxFullScreenShowOptions,
        onReward: (MaxReward) -> Unit,
    ): MaxShowResult = withContext(engine.dispatcher) {
        fun unavailable(kind: MaxAdErrorKind, message: String) = MaxShowResult.Unavailable(MaxAdError(kind, message))
        if (closeRequested) return@withContext unavailable(MaxAdErrorKind.Closed, "The controller is closed.")
        if (!engine.canLoad) return@withContext unavailable(MaxAdErrorKind.Consent, "Ads are not currently allowed.")
        if (engine.showing != null) return@withContext unavailable(MaxAdErrorKind.Busy, "Another full-screen ad is active.")
        if (!platform.hasPresentationHost) return@withContext unavailable(MaxAdErrorKind.NoHost, "A foreground presenter is required.")
        if (state.value !is MaxLoadState.Ready || !isFresh()) {
            if (state.value is MaxLoadState.Ready) {
                discardSource()
                loadState.value = MaxLoadState.Idle
                reportExpiry()
            }
            return@withContext unavailable(MaxAdErrorKind.NotReady, "No ready ad is available.")
        }

        val result = CompletableDeferred<MaxShowResult>()
        presentation = result
        engine.showing = this@MaxFullScreenAd
        reward = null
        expiryJob?.cancel()
        impression?.apply {
            acceptRevenue = true
            if (format == MaxFormat.Rewarded) this.onReward = onReward
        }
        loadState.value = MaxLoadState.Showing
        val started = try {
            engine.applyPresentationMute(platform, options.muted)
            source?.show(options) == true
        } catch (_: Exception) {
            false
        }
        if (!started) {
            receive(MaxAdEvent.DisplayFailed(placement.id, MaxAdError(MaxAdErrorKind.Display, "MAX could not start presentation.")))
        }
        result.await()
    }

    /** Bounds the caller's wait. An active native ad keeps its presentation lock until MAX completes. */
    public suspend fun show(timeout: Duration): MaxShowResult = show(timeout, MaxFullScreenShowOptions())

    public suspend fun show(timeout: Duration, options: MaxFullScreenShowOptions): MaxShowResult {
        require(timeout.isFinite() && timeout.isPositive())
        return withTimeoutOrNull(timeout) { show(options) } ?: MaxShowResult.Unavailable(
            MaxAdError(MaxAdErrorKind.Timeout, "The caller's wait for the full-screen ad timed out."),
        )
    }

    /** Defers destruction while an ad is showing so reward and dismissal callbacks can finish. */
    override suspend fun close(): Unit = withContext(engine.dispatcher) {
        if (!closeRequested) {
            closeRequested = true
            retained.keys.toList().forEach(::scheduleClosedRetirement)
            if (presentation == null) {
                cancelLoading(MaxLoadState.Closed, keepRetained = true)
                finishClose()
            }
        }
    }

    internal fun invalidateInventory() {
        if (closeRequested) return
        if (presentation == null) cancelLoading(MaxLoadState.Idle) else invalidatedWhilePresenting = true
    }

    private fun reloadExpired(ad: MaxAdInfo) {
        if (closeRequested || !engine.canLoad || loadState.value !is MaxLoadState.Ready) return
        markLoaded()
        loadState.value = MaxLoadState.Ready(ad)
        reportExpiry()
        if (loadState.value is MaxLoadState.Ready) dispatch(MaxAdEvent.Loaded(placement.id, ad))
    }

    private fun reportExpiry() {
        engine.expireInventory(placement.id, requestedFormat)
        dispatch(MaxAdEvent.Expired(placement.id))
    }

    private fun markLoaded() {
        loadedAt = TimeSource.Monotonic.markNow()
        expiryJob?.cancel()
        expiryJob = engine.scope.launch {
            delay(lifetime)
            if (loadState.value is MaxLoadState.Ready) {
                discardSource()
                loadState.value = MaxLoadState.Idle
                reportExpiry()
            }
        }
    }

    private fun receive(event: MaxAdEvent) {
        when (event) {
            is MaxAdEvent.Loaded -> {
                val pending = response ?: return
                response = null
                markLoaded()
                pending.complete(MaxLoadState.Ready(event.ad))
                return
            }
            is MaxAdEvent.LoadFailed -> {
                val pending = response ?: return
                response = null
                pending.complete(MaxLoadState.Failed(event.error))
                return
            }
            is MaxAdEvent.DisplayFailed -> {
                if (presentation == null) return
                impression?.apply { acceptRevenue = false; onReward = null }
                endPresentation(MaxShowResult.Unavailable(event.error))
            }
            is MaxAdEvent.Dismissed -> {
                if (presentation == null) return
                endPresentation(MaxShowResult.Dismissed(event.ad, reward))
            }
            else -> if (presentation == null) return
        }
        dispatch(event)
    }

    private fun dispatch(event: MaxAdEvent) {
        engine.emit(event)
        eventStream.tryEmit(event)
        runCatching { onEvent(event) }
    }

    private fun endPresentation(result: MaxShowResult) {
        val pending = presentation ?: return
        presentation = null
        engine.showing = null
        runCatching { engine.applyPresentationMute(platform, null) }
        if (result is MaxShowResult.Dismissed) retainLateCallbacks()
        if (closeRequested) {
            cancelLoading(MaxLoadState.Closed, keepRetained = true)
            finishClose()
        } else {
            loadState.value = MaxLoadState.Idle
            val mayReload = !invalidatedWhilePresenting
            if (!engine.canLoad || invalidatedWhilePresenting) discardSource()
            invalidatedWhilePresenting = false
            if (result is MaxShowResult.Dismissed && policy.reloadAfterDisplay && engine.canLoad && mayReload) {
                val request = currentRequest
                val generation = sourceGeneration
                engine.scope.launch {
                    if (state.value == MaxLoadState.Idle && sourceGeneration == generation) {
                        load(request, MaxLoadOrigin.ReloadAfterDisplay)
                    }
                }
            }
        }
        pending.complete(result)
    }

    private fun rewardGrace(delivery: Impression): Duration =
        if (format == MaxFormat.Rewarded && !delivery.rewarded) policy.rewardCallbackGrace else Duration.ZERO

    private fun paidGrace(delivery: Impression): Duration =
        if (!delivery.paid) policy.paidCallbackGrace else Duration.ZERO

    private fun settleLateCallbacks(delivery: Impression) {
        if (rewardGrace(delivery) == Duration.ZERO && paidGrace(delivery) == Duration.ZERO) releaseRetained(delivery)
    }

    private fun retainLateCallbacks() {
        val delivery = impression ?: return
        val driver = source ?: return
        source = null
        impression = null
        sourceGeneration++
        loadedAt = null
        val grace = maxOf(rewardGrace(delivery), paidGrace(delivery))
        if (grace == Duration.ZERO) {
            delivery.acceptRevenue = false
            runCatching { driver.close() }
            return
        }
        retained[delivery] = driver
        delivery.retainedAt = engine.timeSource.markNow()
        delivery.retentionGrace = grace
        if (closeRequested) scheduleClosedRetirement(delivery)
    }

    private fun retireEligibleCallbacks() {
        retained.keys.filter { it.retainedAt?.elapsedNow()?.let { age -> age >= it.retentionGrace } == true }
            .forEach(::releaseRetained)
    }

    /** A closed controller cannot receive another load call to retire its pending callbacks. */
    private fun scheduleClosedRetirement(delivery: Impression) {
        if (delivery.retirement != null) return
        val remaining = delivery.retentionGrace - (delivery.retainedAt?.elapsedNow() ?: Duration.ZERO)
        if (remaining <= Duration.ZERO) {
            releaseRetained(delivery)
            return
        }
        delivery.retirement = engine.scope.launch {
            delay(remaining)
            releaseRetained(delivery)
        }
    }

    private fun releaseRetained(delivery: Impression) {
        val driver = retained.remove(delivery) ?: return
        delivery.acceptRevenue = false
        delivery.onReward = null
        delivery.retirement?.cancel()
        runCatching { driver.close() }
        if (closeRequested) finishClose()
    }

    private fun finishClose() {
        if (presentation == null && !released) {
            released = true
            release()
        }
    }

    private fun isFresh(): Boolean = source?.isReady == true &&
        loadedAt?.elapsedNow()?.let { it < lifetime } == true

    private fun cancelLoading(terminal: MaxLoadState, keepRetained: Boolean = false) {
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        discardSource()
        loadState.value = terminal
        val pending = loading
        loading = null
        pending?.complete(terminal)
        if (!keepRetained) retained.keys.toList().forEach(::releaseRetained)
    }

    private class Impression(
        var acceptRevenue: Boolean = false,
        var paid: Boolean = false,
        var rewarded: Boolean = false,
        var onReward: ((MaxReward) -> Unit)? = null,
        var retirement: Job? = null,
        var retainedAt: TimeMark? = null,
        var retentionGrace: Duration = Duration.ZERO,
    )

    private fun discardSource() {
        sourceGeneration++
        expiryJob?.cancel()
        expiryJob = null
        impression?.apply { acceptRevenue = false; onReward = null }
        impression = null
        response = null
        loadedAt = null
        val driver = source
        source = null
        runCatching { driver?.close() }
    }
}

private fun MaxFullScreenRequest.sameConfiguration(other: MaxFullScreenRequest): Boolean =
    networkExtras == other.networkExtras && localExtras == other.localExtras
