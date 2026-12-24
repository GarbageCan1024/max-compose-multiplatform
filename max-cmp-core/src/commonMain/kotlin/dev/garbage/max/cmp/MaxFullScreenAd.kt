package dev.garbage.max.cmp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Owns at most one ready ad for a single native format and ad unit. Create it with
 * [MaxAds.fullScreen], preload with [load] and call [show] only when the host can present.
 * [availability] checks freshness without making a request.
 *
 * Cancelling a coroutine waiting for a load or show does not cancel the native operation.
 * Use [cancelPreload] to discard inventory and [close] when the owner is finished.
 *
 * @property requestedFormat The host's format, preserved even when a rewarded interstitial
 *   uses a native MAX Rewarded ad.
 */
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
    internal val inventoryRevision get() = engine.inventoryRevision
    internal val reloadAfterDisplay get() = policy.reloadAfterDisplay
    /** Environment used by [MaxAppOpenCoordinator] to observe foreground and request permission. */
    public val appOpenEnvironment: MaxAppOpenEnvironment = object : MaxAppOpenEnvironment {
        override val dispatcher get() = engine.dispatcher
        override val foreground get() = platform.foreground
        override val initialization get() = engine.state.value
        override val requestPermission get() = engine.canRequestAds
        override val anotherAdShowing get() = engine.presentationBusy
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
    private var presentationDismissed: (() -> Unit)? = null
    private var presentationWatchdog: Job? = null
    private var reward: MaxReward? = null
    private var closeRequested = false
    @Volatile internal var loadGeneration = 0
        private set
    private val retained = mutableMapOf<Impression, MaxFullScreenDriver>()
    private var released = false
    private val lifetime = policy.lifetime ?: checkNotNull(MaxPreloadPolicy.forFormat(format).lifetime)
    private var currentRequest = MaxFullScreenRequest()

    /** Rechecks permission, native readiness and the cache lifetime on the main dispatcher. */
    override suspend fun availability(): MaxFullScreenAvailability = withContext(engine.dispatcher) {
        val ready = state.value is MaxLoadState.Ready && isFresh()
        MaxFullScreenAvailability(
            if (ready) 1 else 0,
            if (ready) loadedAt?.let { lifetime - it.elapsedNow() } else null,
        )
    }

    /** Returns when the shared preload finishes. Cancelling a waiter leaves other callers attached. */
    override suspend fun load(): MaxLoadState = load(MaxFullScreenRequest())

    /**
     * Reuses a fresh ad or joins an in-flight request with matching adapter extras.
     * Different extras wait for the active load to finish before requesting fresh inventory.
     */
    override suspend fun load(request: MaxFullScreenRequest): MaxLoadState = load(request, MaxLoadOrigin.Host)

    override suspend fun load(request: MaxFullScreenRequest, origin: MaxLoadOrigin): MaxLoadState =
        loadAtRevision(request, origin, inventoryRevision.value, loadGeneration)

    /** A lifecycle refill should join or reuse the host's latest request for this inventory. */
    internal suspend fun loadForAppOpen(origin: MaxLoadOrigin): MaxLoadState =
        loadAtRevision(null, origin, inventoryRevision.value, loadGeneration)

    // Capture both values before dispatch, including requests queued from a worker thread.
    internal suspend fun loadAtRevision(
        request: MaxFullScreenRequest?,
        origin: MaxLoadOrigin,
        revision: Long,
        generation: Int,
    ): MaxLoadState = withContext(engine.dispatcher) {
        if (closeRequested) return@withContext MaxLoadState.Closed
        if (!currentInventory(revision) || generation != loadGeneration) return@withContext MaxLoadState.Idle
        val input = request ?: currentRequest
        val snapshot = input.copy(
            networkExtras = input.networkExtras.toMap(),
            localExtras = input.localExtras.snapshot(),
            tag = input.tag ?: currentCoroutineContext()[MaxLoadTag]?.value,
        )
        while (loading != null) {
            val pending = checkNotNull(loading)
            if (currentRequest.sameConfiguration(snapshot)) return@withContext pending.await()
            pending.await()
            if (closeRequested) return@withContext MaxLoadState.Closed
            if (!currentInventory(revision) || generation != loadGeneration) return@withContext MaxLoadState.Idle
        }
        retireEligibleCallbacks()
        if (closeRequested) return@withContext MaxLoadState.Closed
        if (!currentInventory(revision) || generation != loadGeneration) return@withContext MaxLoadState.Idle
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
        val job = engine.scope.launch(start = CoroutineStart.LAZY) {
            val finalState = loadWithRetries(snapshot, origin, revision)
            if (loading === result) {
                loadJob = null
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
        // Revoke the previous creative before the worker can be queued. A synchronous
        // state observer may cancel the request, so register its job before notifying it.
        loadJob = job
        loadState.value = MaxLoadState.Loading
        job.start()
        result.await()
    }

    /** One deadline covers every request and retry delay; retained presentations have their own clocks. */
    private suspend fun loadWithRetries(request: MaxFullScreenRequest, origin: MaxLoadOrigin, revision: Long): MaxLoadState {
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
                val state = loadOnce(request, revision)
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

    private suspend fun loadOnce(request: MaxFullScreenRequest, revision: Long): MaxLoadState {
        currentCoroutineContext().ensureActive()
        if (closeRequested) return MaxLoadState.Closed
        if (!currentInventory(revision) || !engine.canLoad) return MaxLoadState.Idle
        discardSource()
        currentCoroutineContext().ensureActive()
        if (!currentInventory(revision) || !engine.canLoad) return MaxLoadState.Idle
        val result = CompletableDeferred<MaxLoadState>()
        response = result
        val generation = sourceGeneration
        try {
            val delivery = Impression(engine.nextInstanceId(), revision)
            impression = delivery
            val driver = platform.fullscreen(
                format, unitId, placement.copy(
                    networkExtras = placement.networkExtras + request.networkExtras,
                    localExtras = placement.localExtras + request.localExtras,
                ),
                onEvent = { nativeEvent ->
                    engine.scope.launch {
                        // A suspended process can resume callbacks before its cleanup timer.
                        if (delivery.retentionExpired) {
                            releaseRetained(delivery)
                            return@launch
                        }
                        val event = nativeEvent.withInstanceId(delivery.instanceId)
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
                                    runMaxSafely("Reward listener failed.") { onReward?.invoke(event.reward) }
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
            if (generation != sourceGeneration || !currentInventory(revision)) {
                driver.close()
                return MaxLoadState.Idle
            }
            source = driver
            driver.load()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            receive(MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Load, "MAX could not start loading.")))
        }
        return result.await()
    }

    /** Cancels the shared preload for this controller and releases any cached creative. */
    override suspend fun cancelPreload(): Unit = withContext(NonCancellable) {
        withContext(engine.dispatcher) { invalidateInventory() }
    }

    override suspend fun show(): MaxShowResult = show(MaxFullScreenShowOptions())

    /** Shows a cached ad with per-presentation overrides. Use the callback overload for rewards. */
    public suspend fun show(options: MaxFullScreenShowOptions): MaxShowResult = show(options) {}

    /**
     * Presents a cached ad. A missing host, expired creative, busy presenter or revoked
     * request permission produces [MaxShowResult.Unavailable].
     *
     * [onReward] belongs to this show and runs at most once, including for an eligible late
     * reward after dismissal. Capture a stable recipient and avoid crediting the same reward
     * again from the result or the event stream.
     */
    override suspend fun show(
        options: MaxFullScreenShowOptions,
        onReward: (MaxReward) -> Unit,
    ): MaxShowResult = showAtRevision(options, onReward, inventoryRevision.value, loadGeneration)

    // The native presentation can outlive a cancelled coordinator waiter.
    internal suspend fun showForAppOpen(onDismissed: () -> Unit): MaxShowResult =
        showAtRevision(MaxFullScreenShowOptions(), {}, inventoryRevision.value, loadGeneration, onDismissed)

    internal suspend fun showAtRevision(
        options: MaxFullScreenShowOptions,
        onReward: (MaxReward) -> Unit,
        revision: Long,
        generation: Int,
        onDismissed: (() -> Unit)? = null,
    ): MaxShowResult = withContext(engine.dispatcher) {
        fun unavailable(kind: MaxAdErrorKind, message: String) = MaxShowResult.Unavailable(MaxAdError(kind, message))
        if (closeRequested) return@withContext unavailable(MaxAdErrorKind.Closed, "The controller is closed.")
        if (!currentInventory(revision) || generation != loadGeneration) {
            return@withContext unavailable(MaxAdErrorKind.NotReady, "The requested inventory is no longer current.")
        }
        if (engine.presentationBusy) return@withContext unavailable(MaxAdErrorKind.Busy, "Another presentation is active.")
        if (!engine.canLoad) return@withContext unavailable(MaxAdErrorKind.Consent, "Ads are not currently allowed.")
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
        presentationDismissed = onDismissed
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
            // Observers of Showing can synchronously change the publisher or privacy settings.
            currentInventory(revision) && engine.canLoad && source?.show(options) == true
        } catch (_: Exception) {
            false
        }
        if (!started) {
            receive(MaxAdEvent.DisplayFailed(placement.id, MaxAdError(MaxAdErrorKind.Display, "MAX could not start presentation.")))
        } else if (presentation === result) {
            presentationWatchdog = engine.scope.launch { monitorPresentation(result) }
        }
        result.await()
    }

    // A lost hide callback must not permanently block every placement. Never infer a dismissal
    // from a caller timeout, background transition, or unavailable native state.
    private suspend fun monitorPresentation(result: CompletableDeferred<MaxShowResult>) {
        delay(120.seconds)
        if (presentation !== result) return
        MaxLogger.w("Waiting for the MAX $format presentation to finish.")
        fun stopped() = runCatching { source?.isShowing }.getOrNull() == false
        while (presentation === result) {
            if (stopped()) {
                delay(2.seconds)
                if (presentation !== result) return
                if (stopped()) {
                    val error = MaxAdError(MaxAdErrorKind.Timeout, "MAX stopped showing the ad without a completion callback.")
                    MaxLogger.w(error.message)
                    retainLateCallbacks()
                    endPresentation(MaxShowResult.Unavailable(error))
                    dispatch(MaxAdEvent.DisplayFailed(placement.id, error))
                    return
                }
            }
            delay(10.seconds)
        }
    }

    /** Bounds the caller's wait. An active native ad keeps its presentation lock. */
    public suspend fun show(timeout: Duration): MaxShowResult = show(timeout, MaxFullScreenShowOptions())

    /** Returns a timeout error if the wait expires. A visible native ad can still complete later. */
    public suspend fun show(timeout: Duration, options: MaxFullScreenShowOptions): MaxShowResult {
        require(timeout.isFinite() && timeout.isPositive())
        return withTimeoutOrNull(timeout) { show(options) } ?: MaxShowResult.Unavailable(
            MaxAdError(MaxAdErrorKind.Timeout, "The caller's wait for the full-screen ad timed out."),
        )
    }

    /** Defers destruction while an ad is showing so reward and dismissal callbacks can finish. */
    override suspend fun close(): Unit = withContext(NonCancellable) {
        withContext(engine.dispatcher) {
            if (!closeRequested) {
                closeRequested = true
                if (presentation == null) {
                    cancelLoading(MaxLoadState.Closed)
                    finishClose()
                }
            }
        }
    }

    internal fun invalidateInventory() {
        if (closeRequested) return
        currentRequest = MaxFullScreenRequest()
        if (presentation == null) cancelLoading(MaxLoadState.Idle)
        else {
            loadGeneration++
            invalidatedWhilePresenting = true
        }
    }

    private fun reloadExpired(ad: MaxAdInfo) {
        if (closeRequested || !engine.canLoad || loadState.value !is MaxLoadState.Ready) return
        val delivery = impression ?: return
        if (!currentInventory(delivery.revision)) return
        delivery.instanceId = engine.nextInstanceId()
        val replacement = ad.copy(instanceId = delivery.instanceId)
        markLoaded()
        loadState.value = MaxLoadState.Ready(replacement)
        reportExpiry()
        if (loadState.value is MaxLoadState.Ready) dispatch(MaxAdEvent.Loaded(placement.id, replacement))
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
                discardSource()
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
        engine.emitDiagnostic(eventStream, event)
        runMaxSafely("Full-screen ad event listener failed.") { onEvent(event) }
    }

    private fun endPresentation(result: MaxShowResult) {
        val pending = presentation ?: return
        val generation = loadGeneration
        val revision = inventoryRevision.value
        val dismissed = presentationDismissed
        presentationDismissed = null
        presentation = null
        presentationWatchdog?.cancel()
        presentationWatchdog = null
        if (result is MaxShowResult.Dismissed) {
            runMaxSafely("Dismissal listener failed.") { dismissed?.invoke() }
        }
        engine.showing = null
        runMaxSafely("Could not restore the mute setting after presentation.") {
            engine.applyPresentationMute(platform, null)
        }
        if (result is MaxShowResult.Dismissed) retainLateCallbacks()
        if (closeRequested) {
            cancelLoading(MaxLoadState.Closed)
            finishClose()
        } else {
            val mayReload = !invalidatedWhilePresenting
            if (!engine.canLoad || invalidatedWhilePresenting) discardSource()
            invalidatedWhilePresenting = false
            loadState.value = MaxLoadState.Idle
            if (result is MaxShowResult.Dismissed && policy.reloadAfterDisplay && engine.canLoad && mayReload) {
                val request = currentRequest
                engine.scope.launch {
                    if (state.value == MaxLoadState.Idle) {
                        loadAtRevision(request, MaxLoadOrigin.ReloadAfterDisplay, revision, generation)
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
            runMaxSafely("Full-screen ad cleanup failed.") { driver.close() }
            return
        }
        retained[delivery] = driver
        delivery.retainedAt = engine.timeSource.markNow()
        delivery.retentionGrace = grace
        delivery.retirement = engine.scope.launch {
            delay(grace)
            releaseRetained(delivery)
        }
    }

    private fun retireEligibleCallbacks() {
        retained.keys.filter { it.retentionExpired }.forEach(::releaseRetained)
    }

    private fun releaseRetained(delivery: Impression) {
        val driver = retained.remove(delivery) ?: return
        delivery.acceptRevenue = false
        delivery.onReward = null
        delivery.retirement?.cancel()
        runMaxSafely("Full-screen ad cleanup failed.") { driver.close() }
        if (closeRequested) finishClose()
    }

    private fun finishClose() {
        if (presentation == null && !released) {
            released = true
            release()
        }
    }

    private fun currentInventory(revision: Long): Boolean =
        !engine.inventoryChanging && revision == inventoryRevision.value

    private fun isFresh(): Boolean = engine.canLoad && impression?.let { currentInventory(it.revision) } == true &&
        source?.isReady == true &&
        loadedAt?.elapsedNow()?.let { it < lifetime } == true

    private fun cancelLoading(terminal: MaxLoadState) {
        // An immediate Idle collector can start the next request before the setter
        // returns. Detach the old request before any callback can re-enter load().
        val generation = ++loadGeneration
        val job = loadJob
        val pending = loading
        loadJob = null
        loading = null
        discardSource()
        job?.cancel()
        if (generation == loadGeneration && loading == null && source == null) loadState.value = terminal
        pending?.complete(terminal)
    }

    private class Impression(
        var instanceId: Long,
        val revision: Long,
        var acceptRevenue: Boolean = false,
        var paid: Boolean = false,
        var rewarded: Boolean = false,
        var onReward: ((MaxReward) -> Unit)? = null,
        var retirement: Job? = null,
        var retainedAt: TimeMark? = null,
        var retentionGrace: Duration = Duration.ZERO,
    ) {
        val retentionExpired: Boolean get() = retainedAt?.let { it.elapsedNow() >= retentionGrace } == true
    }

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
        runMaxSafely("Full-screen ad cleanup failed.") { driver?.close() }
    }
}

private fun MaxFullScreenRequest.sameConfiguration(other: MaxFullScreenRequest): Boolean =
    networkExtras == other.networkExtras && localExtras == other.localExtras
