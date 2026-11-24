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
    fun reportTimeout(error: MaxAdError) = Unit
    fun setRetryPending(pending: Boolean) = Unit
    fun prepareAttempt(attempt: Int) = Unit
}

/** Owns a MAX Banner view independently of Compose. Construct it with the platform factory. */
public class MaxBannerController<T> internal constructor(
    private val create: (MaxPlacement, MaxBannerConfiguration, (MaxAdEvent) -> Unit) -> MaxBannerHandle<T>,
    private val onEvent: (MaxAdEvent) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val permission: StateFlow<Boolean> = MaxAds.canRequestAds,
    private val inventoryRevision: StateFlow<Long> = MaxAds.adInventoryRevision,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val globalEvent: (MaxAdEvent) -> Unit = {},
) : MaxBannerControl {
    private val loadState = MutableStateFlow<MaxLoadState>(MaxLoadState.Idle)
    override val state: StateFlow<MaxLoadState> = loadState.asStateFlow()
    private val eventStream = MutableSharedFlow<MaxAdEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<MaxAdEvent> = eventStream.asSharedFlow()
    private val viewState = MutableStateFlow<T?>(null)
    public val views: StateFlow<T?> = viewState.asStateFlow()
    private inner class Entry {
        lateinit var handle: MaxBannerHandle<T>
        var ready: MaxAdInfo? = null
        var retired = false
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
    private val visibility = MutableStateFlow(false)
    private var pending: CompletableDeferred<MaxLoadState>? = null
    private var pendingIsFresh = false
    private class RefreshIntent(val result: CompletableDeferred<MaxLoadState>, visibleOnly: Boolean) {
        val visibleOnly = MutableStateFlow(visibleOnly)
    }
    private var manual: RefreshIntent? = null
    private val refreshWorkers = mutableMapOf<CompletableDeferred<MaxLoadState>, Job?>()

    public val view: T get() = checkNotNull(viewState.value) { "No Banner view is available. Observe views for recovery." }

    internal fun bind(placement: MaxPlacement, config: MaxBannerConfiguration) {
        setConfiguration(placement, config)
        val inventory = inventoryRevision.value
        scope.launch(dispatcher) {
            inventoryRevision.first { it != inventory }
            close()
        }
    }

    private fun retire(entry: Entry?) {
        if (entry == null || entry.retired) return
        entry.retired = true
        entry.handle.close()
    }

    private fun createEntry(): Entry {
        val entry = Entry()
        entry.handle = create(placement, config) { event ->
            if (!entry.retired && state.value != MaxLoadState.Closed) receive(entry, event)
        }
        entry.handle.observeRequests {
            if (!entry.retired && state.value != MaxLoadState.Closed && pending == null && entry === displayed) {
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
            viewState.value = it.handle.view
            it.handle.setVisible(visibility.value)
        }
    }

    private fun beginRequest(
        entry: Entry, fresh: Boolean,
        admission: suspend () -> Unit = { visibility.first { it }; Unit },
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
            if (pending !== result) return@launch
            val error = MaxAdError(MaxAdErrorKind.Timeout, "MAX did not complete the banner request.")
            entry.handle.reportTimeout(error)
            watchdog = null
            // Retire before resuming waiters, including Main.immediate callers.
            retire(entry)
            if (spare === entry) spare = null
            if (displayed === entry) {
                displayed = null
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
        waiter?.complete(result)
        entry?.takeUnless { it.retired }?.handle?.setRetryPending(false)
    }

    private fun emit(event: MaxAdEvent) {
        globalEvent(event)
        eventStream.tryEmit(event)
        runCatching { onEvent(event) }
    }

    private fun receive(entry: Entry, event: MaxAdEvent) {
        when (event) {
            is MaxAdEvent.Loaded -> {
                if (requesting !== entry) return
                entry.ready = event.ad
                if (displayed !== entry) {
                    val previous = displayed
                    displayed = entry
                    spare = previous
                    previous?.handle?.setVisible(false)
                    viewState.value = entry.handle.view
                    entry.handle.setVisible(visibility.value)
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
        emit(event)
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
            if (pending !== sequence || entry.retired || state.value == MaxLoadState.Closed) return@launch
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

    override suspend fun load(timeout: Duration): MaxLoadState = withContext(dispatcher) {
        require(timeout.isFinite() && timeout.isPositive())
        withTimeoutOrNull(timeout) { request(force = false) } ?: callerTimeout()
    }

    public suspend fun load(
        placement: MaxPlacement,
        configuration: MaxBannerConfiguration,
        timeout: Duration = 30.seconds,
    ): MaxLoadState = withContext(dispatcher) {
        require(timeout.isFinite() && timeout.isPositive())
        if (state.value == MaxLoadState.Closed) return@withContext MaxLoadState.Closed
        val tag = configuration.loadTag ?: currentCoroutineContext()[MaxLoadTag]?.value ?: config.loadTag
        setConfiguration(placement, configuration.copy(loadTag = tag))
        load(timeout)
    }

    /** Cancelling or timing out a waiter does not cancel the accepted refresh intent. */
    override suspend fun refresh(timeout: Duration): MaxLoadState = withContext(dispatcher) {
        require(timeout.isFinite() && timeout.isPositive())
        val result = queueRefresh(visibleOnly = false)
        withTimeoutOrNull(timeout) { result.await() } ?: callerTimeout()
    }

    /** Coalesces UI signals until a visible refresh starts. Ownership lasts until close or reconfiguration. */
    override suspend fun enqueueRefresh(): Unit = withContext(dispatcher) {
        queueRefresh(visibleOnly = true)
        Unit
    }

    private fun queueRefresh(visibleOnly: Boolean): CompletableDeferred<MaxLoadState> {
        manual?.let {
            if (!visibleOnly) it.visibleOnly.value = false
            return it.result
        }
        val result = CompletableDeferred<MaxLoadState>()
        if (state.value == MaxLoadState.Closed) return result.apply { complete(MaxLoadState.Closed) }
        val intent = RefreshIntent(result, visibleOnly)
        manual = intent
        refreshWorkers[result] = null
        val job = scope.launch(dispatcher) {
            pending?.await()
            val outcome = request(force = true) {
                combine(visibility, intent.visibleOnly) { visible, required -> visible || !required }.first { it }
                if (manual === intent) manual = null
            }
            result.complete(outcome)
            refreshWorkers.remove(result)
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

    private suspend fun request(force: Boolean, admit: suspend () -> Unit = {}): MaxLoadState {
        while (true) {
            if (state.value == MaxLoadState.Closed) return MaxLoadState.Closed
            if (!force && state.value is MaxLoadState.Ready) return state.value
            if (!permission.value) return MaxLoadState.Failed(MaxAdError(MaxAdErrorKind.Consent, "Ads are not currently allowed."))
            val current = pending
            if (current != null) {
                val fresh = pendingIsFresh
                val outcome = current.await()
                if (!force || fresh) return outcome
                continue
            }
            // A second native request may have suspended this worker after it first became visible.
            // Keep UI intents gated until the actual load; explicit refreshes can preload offscreen.
            admit()
            if (pending != null) continue
            if (state.value == MaxLoadState.Closed) return MaxLoadState.Closed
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
            if (pending != null) continue
            val result = beginRequest(entry, fresh = true, admission = admit)
            val started = try { entry.handle.preload() } catch (_: Exception) {
                receive(entry, MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Load, "MAX could not start the banner request.")))
                true
            }
            if (pending === result) pendingIsFresh = started
            val outcome = result.await()
            if (!force || started) return outcome
        }
    }

    private fun recoverVisible() {
        if (displayed == null && visibility.value && permission.value && state.value != MaxLoadState.Closed) {
            runCatching { ensureDisplayed() }.onFailure {
                val error = bannerCreationError(it)
                loadState.value = MaxLoadState.Failed(error)
                emit(MaxAdEvent.LoadFailed(placement.id, error))
            }
        }
    }

    override suspend fun setVisible(visible: Boolean): Unit = withContext(dispatcher) {
        if (state.value != MaxLoadState.Closed) {
            visibility.value = visible
            if (visible) recoverVisible()
            displayed?.handle?.setVisible(visible)
        }
    }

    override suspend fun close(): Unit = withContext(dispatcher) {
        if (state.value != MaxLoadState.Closed) {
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
            views.retired.forEach { runCatching(it) }
        }
    }
}

internal val maxBannerInstances = MaxBannerInstances()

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

internal suspend fun <T> createBannerController(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
    create: (MaxPlacement, MaxBannerConfiguration, (MaxAdEvent) -> Unit) -> MaxBannerHandle<T>,
): MaxBannerController<T> {
    var opened: MaxBannerController<T>? = null
    try {
        return withContext(Dispatchers.Main.immediate) {
            val controller = MaxBannerController(create, onEvent, globalEvent = MaxAds::reportPlatformEvent)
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
