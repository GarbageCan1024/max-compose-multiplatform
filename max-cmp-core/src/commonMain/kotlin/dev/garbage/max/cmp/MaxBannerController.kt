@file:OptIn(MaxPlatformViewApi::class)


package dev.garbage.max.cmp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal interface MaxBannerHandle<T> : MaxEmbeddedView<T> {
    fun preload(): Boolean
    fun observeRequests(onStart: () -> Unit) = Unit
    fun observeWindow(onChange: (Boolean) -> Unit) = Unit
    fun setRequestGuard(canRequest: () -> Boolean) = Unit
    fun reportTimeout(error: MaxAdError) = Unit
    fun setRetryPending(pending: Boolean) = Unit
    fun prepareAttempt(attempt: Int) = Unit
}

/**
 * Owns a banner outside Compose. Create it with the platform's `openMaxBannerController`,
 * observe [views] for replacements, and forward host visibility through [setVisible].
 *
 * Call [close] when the owner ends. A change of inventory can also close the controller.
 * Open a new controller when requests are allowed again.
 */
public class MaxBannerController<T> internal constructor(
    private val create: (MaxPlacement, MaxBannerConfiguration, (MaxAdEvent) -> Unit) -> MaxBannerHandle<out T>,
    private val onEvent: (MaxAdEvent) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val permission: StateFlow<Boolean> = MaxAds.canRequestAds,
    private val inventoryRevision: StateFlow<Long> = MaxAds.adInventoryRevision,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val globalEvent: (MaxAdEvent) -> Unit = {},
    private val inventoryChanging: () -> Boolean = { false },
) : MaxBannerControl {
    private val inventory = inventoryRevision.value
    private val loadState = MutableStateFlow<MaxLoadState>(MaxLoadState.Idle)
    override val state: StateFlow<MaxLoadState> = loadState.asStateFlow()
    private val eventStream = MutableSharedFlow<MaxAdEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<MaxAdEvent> = eventStream.asSharedFlow()
    private val viewState = MutableStateFlow<T?>(null)
    /** The current platform view. Remove the old view when this changes, including a transition to null. */
    public val views: StateFlow<T?> = viewState.asStateFlow()
    private inner class Entry {
        lateinit var handle: MaxBannerHandle<out T>
        var ready: MaxAdInfo? = null
        var retired = false
        var windowVisible = true
    }
    private var displayed: Entry? = null
    private var spare: Entry? = null
    private var requesting: Entry? = null
    private lateinit var placement: MaxPlacement
    private lateinit var config: MaxBannerConfiguration
    private var watchdog: Job? = null
    private var retryJob: Job? = null
    private var attempt = 0
    private var retryDelay = Duration.ZERO
    private var retryAdmission: suspend () -> Unit = {}
    private var requestedVisible = false
    private val visibility = MutableStateFlow(false)
    private var pending: CompletableDeferred<MaxLoadState>? = null
    private var pendingIsFresh = false
    private class RefreshIntent(val result: CompletableDeferred<MaxLoadState>, visibleOnly: Boolean) {
        val visibleOnly = MutableStateFlow(visibleOnly)
    }
    private var manual: RefreshIntent? = null
    private val refreshWorkers = mutableMapOf<CompletableDeferred<MaxLoadState>, Job?>()

    /** Returns the current view or throws [IllegalStateException] if unavailable. Prefer [views] during recovery. */
    public val view: T get() = checkNotNull(viewState.value) { "No Banner view is available. Observe views for recovery." }

    internal fun bind(placement: MaxPlacement, config: MaxBannerConfiguration) {
        if (!isCurrent()) return
        setConfiguration(placement, config)
        scope.launch(dispatcher) {
            inventoryRevision.first { it != inventory }
            closeNow()
        }
    }

    // The revision collector can still be queued when a native callback or host call arrives.
    private fun isCurrent(): Boolean {
        if (state.value == MaxLoadState.Closed) return false
        if (inventory == inventoryRevision.value && !inventoryChanging()) return true
        closeNow()
        return false
    }

    private fun updateVisibility() {
        // An absent view may be recreated. Once created, its window must admit the request.
        visibility.value = requestedVisible && displayed?.windowVisible != false
    }

    private fun retire(entry: Entry?) {
        if (entry == null || entry.retired) return
        entry.retired = true
        entry.handle.close()
    }

    private fun createEntry(): Entry {
        val entry = Entry()
        entry.handle = create(placement, config) { event ->
            if (!entry.retired && isCurrent()) {
                if (event is MaxAdEvent.Loaded && !permission.value) closeNow() else receive(entry, event)
            }
        }
        entry.handle.setRequestGuard {
            !entry.retired && inventory == inventoryRevision.value && !inventoryChanging() && permission.value
        }
        entry.handle.observeWindow { visible ->
            entry.windowVisible = visible
            if (entry === displayed && !entry.retired) updateVisibility()
        }
        entry.handle.observeRequests {
            if (!entry.retired && isCurrent() && permission.value && pending == null && entry === displayed) {
                beginRequest(entry, fresh = false)
            }
        }
        return entry
    }

    private fun setConfiguration(placement: MaxPlacement, config: MaxBannerConfiguration) {
        val snapshot = placement.copy(networkExtras = placement.networkExtras.toMap(), localExtras = placement.localExtras.snapshot())
        if (::placement.isInitialized && snapshot == this.placement && config == this.config) return
        val failure = MaxLoadState.Failed(MaxAdError(MaxAdErrorKind.Configuration, "The banner configuration changed."))
        cancelRefreshes(failure)
        val previous = pending
        watchdog?.cancel()
        retryJob?.cancel()
        retryJob = null
        pending = null
        retire(requesting)
        retire(displayed)
        retire(spare)
        displayed = null
        requesting = null
        spare = null
        this.placement = snapshot
        this.config = config
        loadState.value = MaxLoadState.Idle
        viewState.value = null
        try {
            ensureDisplayed()
        } catch (failure: Exception) {
            val error = bannerCreationError(failure)
            loadState.value = MaxLoadState.Failed(error)
            emit(MaxAdEvent.LoadFailed(placement.id, error))
        } finally {
            previous?.complete(failure)
        }
    }

    private fun ensureDisplayed(): Entry {
        displayed?.let { return it }
        return createEntry().also {
            displayed = it
            updateVisibility()
            viewState.value = it.handle.view
            it.handle.setVisible(requestedVisible)
        }
    }

    private fun beginRequest(
        entry: Entry, fresh: Boolean,
        admission: suspend () -> Unit = { while (!visibility.value) visibility.first { it } },
    ): CompletableDeferred<MaxLoadState> {
        val result = CompletableDeferred<MaxLoadState>()
        pending = result
        requesting = entry
        pendingIsFresh = fresh
        attempt = 1
        retryDelay = config.retryDelay
        retryAdmission = admission
        entry.handle.prepareAttempt(attempt)
        loadState.value = displayed?.ready?.let(MaxLoadState::Ready) ?: MaxLoadState.Loading
        watchdog = scope.launch(dispatcher) {
            delay(config.loadTimeout)
            if (pending !== result || !isCurrent()) return@launch
            val error = MaxAdError(MaxAdErrorKind.Timeout, "MAX did not complete the banner request.")
            entry.handle.reportTimeout(error)
            watchdog = null
            // Retire before resuming waiters, including Main.immediate callers.
            retire(entry)
            if (spare === entry) spare = null
            if (displayed === entry) {
                displayed = null
                updateVisibility()
                viewState.value = null
            }
            finishRequest(MaxLoadState.Failed(error))
            emit(MaxAdEvent.LoadFailed(placement.id, error))
            recoverVisible()
        }
        return result
    }

    private fun finishRequest(result: MaxLoadState) {
        watchdog?.cancel()
        watchdog = null
        retryJob?.cancel()
        retryJob = null
        val entry = requesting
        val waiter = pending
        pending = null
        requesting = null
        loadState.value = if (result == MaxLoadState.Closed) result
            else displayed?.ready?.let(MaxLoadState::Ready) ?: result
        waiter?.complete(if (isCurrent()) result else MaxLoadState.Closed)
        entry?.takeUnless { it.retired }?.handle?.setRetryPending(false)
    }

    private fun emit(event: MaxAdEvent) {
        globalEvent(event)
        eventStream.tryEmit(event)
        runMaxSafely("Banner event listener failed.") { onEvent(event) }
    }

    private fun receive(entry: Entry, event: MaxAdEvent) {
        when (event) {
            is MaxAdEvent.Loaded -> {
                if (requesting !== entry) return
                entry.ready = event.ad
                if (displayed !== entry) {
                    val previous = displayed
                    displayed = entry
                    updateVisibility()
                    spare = previous
                    previous?.handle?.setVisible(false)
                    viewState.value = entry.handle.view
                    entry.handle.setVisible(requestedVisible)
                }
                finishRequest(MaxLoadState.Ready(event.ad))
            }
            is MaxAdEvent.LoadFailed -> {
                if (requesting !== entry) return
                if (retry(event.error, entry)) return
                finishRequest(MaxLoadState.Failed(event.error))
            }
            else -> Unit
        }
        if (isCurrent()) emit(event)
    }

    private fun retry(error: MaxAdError, entry: Entry): Boolean {
        val sequence = pending ?: return false
        if (!error.isRetryableLoadFailure() || attempt >= config.attempts || !permission.value) return false
        // The native adapter must not restart automatic refresh during the wrapper's backoff.
        entry.handle.setRetryPending(true)
        retryJob?.cancel()
        val wait = retryDelay
        retryDelay = minOf(retryDelay * config.retryBackoff.multiplier, config.retryBackoff.maximumDelay)
        retryJob = scope.launch(dispatcher) {
            delay(wait)
            retryAdmission()
            if (pending !== sequence || entry.retired || !isCurrent()) return@launch
            if (!permission.value) {
                val denied = MaxAdError(MaxAdErrorKind.Consent, "Ads are not currently allowed.")
                finishRequest(MaxLoadState.Failed(denied))
                emit(MaxAdEvent.LoadFailed(placement.id, denied))
                return@launch
            }
            attempt++
            entry.handle.prepareAttempt(attempt)
            try {
                entry.handle.preload()
            } catch (_: Exception) {
                receive(entry, MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Load, "MAX could not start the banner request.")))
            }
        }
        return true
    }

    /** Returns a ready ad if available or waits up to [timeout] for a load. Use [refresh] for a replacement. */
    override suspend fun load(timeout: Duration): MaxLoadState = withContext(dispatcher) {
        require(timeout.isFinite() && timeout.isPositive())
        withTimeoutOrNull(timeout) { request() } ?: callerTimeout()
    }

    /**
     * Switches to [placement] and [configuration] before loading. A change retires old views
     * and pending refreshes. [timeout] bounds the caller's wait. The request sequence has its
     * own deadline in [MaxBannerConfiguration.loadTimeout].
     */
    public suspend fun load(
        placement: MaxPlacement,
        configuration: MaxBannerConfiguration,
        timeout: Duration = 30.seconds,
    ): MaxLoadState = withContext(dispatcher) {
        require(timeout.isFinite() && timeout.isPositive())
        if (!isCurrent()) return@withContext MaxLoadState.Closed
        val tag = configuration.loadTag ?: currentCoroutineContext()[MaxLoadTag]?.value ?: config.loadTag
        setConfiguration(placement, configuration.copy(loadTag = tag))
        load(timeout)
    }

    /**
     * Requests a replacement even when the banner is offscreen. Cancelling the waiter or
     * reaching [timeout] leaves the accepted refresh queued. Use [enqueueRefresh] for UI events.
     */
    override suspend fun refresh(timeout: Duration): MaxLoadState = withContext(dispatcher) {
        require(timeout.isFinite() && timeout.isPositive())
        val result = queueRefresh(visibleOnly = false)
        withTimeoutOrNull(timeout) { result.await() } ?: callerTimeout()
    }

    /** Coalesces UI signals until a visible refresh starts. Ownership lasts until close or reconfiguration. */
    override suspend fun enqueueRefresh(): Unit = withContext(dispatcher) {
        queueRefresh(visibleOnly = true)
    }

    private fun queueRefresh(visibleOnly: Boolean): CompletableDeferred<MaxLoadState> {
        if (!isCurrent()) return CompletableDeferred(MaxLoadState.Closed)
        manual?.let {
            if (!visibleOnly) it.visibleOnly.value = false
            return it.result
        }
        val result = CompletableDeferred<MaxLoadState>()
        val intent = RefreshIntent(result, visibleOnly)
        manual = intent
        refreshWorkers[result] = null
        val job = scope.launch(dispatcher) {
            val outcome = try {
                pending?.await()
                request(intent)
            } finally {
                // Admission can be rejected before the visibility gate runs.
                if (manual === intent) manual = null
                refreshWorkers.remove(result)
            }
            result.complete(outcome)
        }
        if (!result.isCompleted) refreshWorkers[result] = job
        return result
    }

    private fun cancelRefreshes(outcome: MaxLoadState) {
        val workers = refreshWorkers.toMap()
        refreshWorkers.clear()
        manual = null
        workers.forEach { (result, job) -> job?.cancel(); result.complete(outcome) }
    }

    private fun callerTimeout(): MaxLoadState = MaxLoadState.Failed(
        MaxAdError(MaxAdErrorKind.Timeout, "The banner caller timed out waiting for MAX."),
    )

    private suspend fun request(intent: RefreshIntent? = null): MaxLoadState {
        val force = intent != null
        val admit: suspend () -> Unit = {
            // combine can emit a previous visible frame after the window has been hidden again.
            while (intent != null && intent.visibleOnly.value && !visibility.value) {
                combine(visibility, intent.visibleOnly) { visible, required -> visible || !required }.first { it }
            }
        }
        while (true) {
            if (!isCurrent()) return MaxLoadState.Closed
            if (!permission.value) return MaxLoadState.Failed(MaxAdError(MaxAdErrorKind.Consent, "Ads are not currently allowed."))
            if (!force && state.value is MaxLoadState.Ready) return state.value
            val current = pending
            if (current != null) {
                val fresh = pendingIsFresh
                val outcome = current.await()
                if (!isCurrent()) return MaxLoadState.Closed
                if (!force || fresh) return outcome
                continue
            }
            // A second native request may have suspended this worker after it first became visible.
            // Keep UI intents gated until the actual load; explicit refreshes can preload offscreen.
            admit()
            if (pending != null) continue
            if (!isCurrent()) return MaxLoadState.Closed
            if (!permission.value) return MaxLoadState.Failed(MaxAdError(MaxAdErrorKind.Consent, "Ads are not currently allowed."))
            val entry = try {
                val shown = ensureDisplayed()
                // Keep a manual Banner creative visible until its replacement succeeds.
                // Reuse two native views so repeated refreshes do not accumulate retired views.
                if (force && config.refresh == MaxBannerRefresh.Manual && shown.ready != null) {
                    spare ?: createEntry().also { spare = it }
                } else shown
            } catch (cause: Exception) {
                val failure = MaxLoadState.Failed(bannerCreationError(cause))
                loadState.value = displayed?.ready?.let(MaxLoadState::Ready) ?: failure
                emit(MaxAdEvent.LoadFailed(placement.id, failure.error))
                return failure
            }
            if (!isCurrent()) return MaxLoadState.Closed
            if (pending != null || (intent?.visibleOnly?.value == true && !visibility.value)) continue
            if (manual === intent) manual = null
            val result = beginRequest(entry, fresh = true, admission = admit)
            if (!isCurrent()) return MaxLoadState.Closed
            val started = try { entry.handle.preload() } catch (_: Exception) {
                receive(entry, MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Load, "MAX could not start the banner request.")))
                true
            }
            if (pending === result) pendingIsFresh = started
            val outcome = result.await()
            if (!isCurrent()) return MaxLoadState.Closed
            if (!force || started) return outcome
        }
    }

    private fun recoverVisible() {
        if (displayed == null && requestedVisible && permission.value && isCurrent()) {
            runCatching { ensureDisplayed() }.onFailure {
                val error = bannerCreationError(it)
                loadState.value = MaxLoadState.Failed(error)
                emit(MaxAdEvent.LoadFailed(placement.id, error))
            }
        }
    }

    /** Controls automatic refresh and visibility-gated requests. Forward changes even when the view is absent. */
    override suspend fun setVisible(visible: Boolean): Unit = withContext(dispatcher) {
        if (isCurrent()) {
            requestedVisible = visible
            if (visible) recoverVisible()
            displayed?.handle?.setVisible(visible)
            updateVisibility()
        }
    }

    /** Permanently retires views and completes pending operations with [MaxLoadState.Closed]. */
    override suspend fun close(): Unit = withContext(NonCancellable) {
        withContext(dispatcher) { closeNow() }
    }

    private fun closeNow() {
        if (state.value == MaxLoadState.Closed) return
        loadState.value = MaxLoadState.Closed
        retire(requesting)
        retire(displayed)
        retire(spare)
        displayed = null
        spare = null
        viewState.value = null
        finishRequest(MaxLoadState.Closed)
        cancelRefreshes(MaxLoadState.Closed)
        scope.cancel()
    }
}

/** MAX defers final disposal if sibling views still use the same ad unit. Main thread only. */
internal class MaxBannerInstances {
    private class UnitViews(var active: Int = 0, val retired: MutableList<() -> Unit> = mutableListOf())
    private val units = mutableMapOf<String, UnitViews>()

    fun checkCapacity(unit: String) {
        val views = units[unit] ?: return
        check(views.active + views.retired.size < 16) { "Close existing Banner views for this ad unit before creating more." }
    }

    fun register(unit: String) {
        checkCapacity(unit)
        units.getOrPut(unit) { UnitViews() }.active++
    }

    fun retire(unit: String, dispose: () -> Unit) {
        val views = checkNotNull(units[unit])
        views.retired.add(dispose)
        if (--views.active == 0) {
            units.remove(unit)
            views.retired.forEach { release -> runMaxSafely("Banner cleanup failed.", release) }
        }
    }
}

internal val maxBannerInstances = MaxBannerInstances()

/** A refreshed view can receive revenue for an earlier creative. Never key by ad unit or metadata. */
internal class MaxBannerCreativeIds<A : Any>(
    private val weak: (A) -> () -> A?,
    private val nextId: () -> Long = MaxAds::nextInstanceId,
) {
    private val entries = mutableListOf<Pair<() -> A?, Long>>()

    operator fun get(ad: A): Long {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val (ref, id) = iterator.next()
            val creative = ref()
            if (creative == null) iterator.remove()
            else if (creative === ad) return id
        }
        return nextId().also { entries += weak(ad) to it }
    }
}

internal class MaxBannerLoadTracker(
    private val placement: MaxPlacement,
    private val adUnitId: String,
    private val tag: String?,
    private val startLoad: (MaxLoadAttempt) -> MaxLoadTrace = {
        MaxAds.startLoad(it.placementId, it.format, it.attempt, it.origin, it.adUnitId ?: adUnitId, it.tag)
    },
    private val finishLoad: (MaxLoadTrace, MaxLoadResult, MaxAdInfo?) -> Unit = MaxAds::finishLoad,
) {
    private var trace: MaxLoadTrace? = null
    private var sequenceOrigin = MaxLoadOrigin.Host

    fun start(origin: MaxLoadOrigin, attempt: Int = 1) {
        if (trace != null) return
        if (attempt == 1) sequenceOrigin = origin
        trace = startLoad(MaxLoadAttempt(0, placement.id, MaxFormat.Banner, attempt, sequenceOrigin, tag, adUnitId))
    }

    fun complete(result: MaxLoadResult, ad: MaxAdInfo? = null) {
        val started = trace ?: return
        trace = null
        finishLoad(started, result, ad)
    }
}

// Keep the only dispatcher switch inside the cancellation guard, including for managed Banners.
internal suspend fun <T> createBannerController(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
    create: (MaxPlacement, MaxBannerConfiguration, (MaxAdEvent) -> Unit) -> MaxBannerHandle<out T>,
): MaxBannerController<T> {
    var opened: MaxBannerController<T>? = null
    try {
        return withContext(Dispatchers.Main.immediate) {
            val controller = MaxBannerController<T>(create, onEvent, globalEvent = MaxAds::reportPlatformEvent,
                inventoryChanging = { MaxAds.inventoryChanging })
            val tag = configuration.loadTag ?: currentCoroutineContext()[MaxLoadTag]?.value
            controller.bind(placement, configuration.copy(loadTag = tag))
            opened = controller
            controller
        }
    } catch (cancelled: CancellationException) {
        withContext(NonCancellable) { opened?.close() }
        throw cancelled
    }
}

/** Coalesces refresh signals while a native request is active or the view is hidden. */
internal class MaxBannerRefreshQueue {
    var loading = false
        private set
    private var pending = false

    fun enqueue() { pending = true }

    fun takeIfVisible(visible: Boolean): Boolean {
        if (!visible || loading || !pending) return false
        pending = false
        return true
    }

    fun started() { loading = true }
    fun finished() { loading = false }
}

private fun bannerCreationError(cause: Throwable): MaxAdError =
    if (cause is MissingMaxAdUnitId) cause.toAdError()
    else MaxAdError(MaxAdErrorKind.Busy, "A Banner view is unavailable; close sibling views for this ad unit before retrying.")
