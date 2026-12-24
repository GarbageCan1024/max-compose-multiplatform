package dev.garbage.max.cmp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Process-wide entry point for AppLovin MAX on Android and iOS.
 *
 * Configure the platform host, then call [initialize] with the SDK key and the consent flow
 * chosen by the app. Observe [canRequestAds] before opening ad inventory. Controllers
 * and revenue subscriptions belong to the caller and should be closed by their owners.
 *
 * This example preloads a rewarded ad and asks for a decision when it is ready.
 *
 * ```kotlin
 * suspend fun offerReward(
 *     placement: MaxPlacement,
 *     transaction: String,
 *     userAccepted: suspend () -> Boolean,
 *     grantOnce: (String, MaxReward) -> Unit,
 * ) {
 *     if (!MaxAds.canRequestAds.value) return
 *     val rewarded = MaxAds.fullScreen(MaxFormat.Rewarded, placement)
 *     try {
 *         if (rewarded.load() is MaxLoadState.Ready && userAccepted()) {
 *             val options = MaxFullScreenShowOptions(customData = transaction)
 *             rewarded.show(options) { reward -> grantOnce(transaction, reward) }
 *         }
 *     } finally {
 *         rewarded.close()
 *     }
 * }
 * ```
 *
 * The callback can arrive after dismissal. Use a unique transaction ID tied to the
 * intended recipient and retain the grant handler beyond the screen's lifetime.
 */
public object MaxAds : MaxAdManager, MaxConsentControls, MaxPublisherControls, MaxSdkDiagnostics {
    override val consentControls: MaxConsentControls get() = this
    override val publisherControls: MaxPublisherControls get() = this
    override val diagnostics: MaxSdkDiagnostics get() = this
    override val appOpenEnvironment: MaxAppOpenEnvironment = object : MaxAppOpenEnvironment {
        override val dispatcher get() = engine.dispatcher
        override val foreground get() = maxPlatform().foreground
        override val initialization get() = engine.state.value
        override val requestPermission get() = engine.canRequestAds
        override val anotherAdShowing get() = engine.presentationBusy
        override val clickSequence get() = engine.clickSequence
    }
    override suspend fun awaitNativeFeedCapacity(): Unit = nativeFeeds.awaitCapacity()
    private val engine = MaxEngine({ maxPlatform() }, Dispatchers.Main.immediate)
    override val nativeFeeds: MaxNativeFeedManager by lazy { MaxNativeFeedManager() }

    override val state: StateFlow<MaxInitializationState> get() = engine.state
    override val consent: StateFlow<MaxConsentState> get() = engine.consent
    override val canRequestAds: StateFlow<Boolean> get() = engine.canRequestAds

    /** Diagnostic events. Use the controller callback for delivery of business-critical rewards. */
    override val events: SharedFlow<MaxAdEvent> get() = engine.events
    override val loadTelemetry: SharedFlow<MaxLoadTelemetry> get() = engine.loadTelemetry
    override val loadMeasurements: SharedFlow<MaxLoadMeasurement> get() = engine.loadMeasurements
    override val adapterStartup: StateFlow<MaxAdapterStartup> get() = engine.adapterStartup
    /** SDK-reported requests for Banner and full-screen formats. */
    override val requests: SharedFlow<MaxAdRequest> get() = engine.requests
    override val privacyOptionsAvailable: StateFlow<Boolean> get() = engine.privacyOptionsAvailable
    /** Changes when cached ads must be discarded, including after a publisher or privacy change. */
    public val adInventoryRevision: StateFlow<Long> get() = engine.inventoryRevision
    internal val inventoryChanging: Boolean get() = engine.inventoryChanging
    override val publisherInfo: StateFlow<MaxPublisherInfo> get() = engine.publisherInfo

    /** Starts MAX using [MaxStartupOptions] defaults and waits for the startup result. */
    public suspend fun initialize(configuration: MaxConfiguration): MaxInitializationState = engine.initialize(configuration)

    /**
     * Joins a matching startup already in progress. Once native startup is committed,
     * retry a timeout with the same settings. Incompatible startup settings return
     * [MaxInitializationState.Failed] without replacing the active SDK configuration.
     *
     * A [MaxInitializationState.Ready] result can coexist with [canRequestAds] being false,
     * for example when [MaxStartupOptions.requireTestMode] is enabled outside test mode.
     */
    override suspend fun initialize(configuration: MaxConfiguration, options: MaxStartupOptions): MaxInitializationState =
        engine.initialize(configuration, options)

    /**
     * Subscribes to future [MaxAdEvent.Paid] callbacks across all placements on the main
     * dispatcher. Register before displaying ads, keep the listener alive for late callbacks,
     * and call [MaxRevenueSubscription.close] when its owner stops tracking revenue.
     *
     * The same revenue event can appear in [events] and the controller callback. Choose one
     * delivery path for analytics. [MaxAdInfo.instanceId] can correlate revenue to an ad.
     */
    public suspend fun addRevenueListener(listener: (MaxAdEvent.Paid) -> Unit): MaxRevenueSubscription =
        engine.addRevenueListener(listener)

    /**
     * Refreshes UMP consent information. Set [present] to true to display a required form.
     * Keep the presenter available until completion. MAX-managed sessions reject this operation.
     */
    override suspend fun refreshConsent(
        configuration: MaxConsentConfiguration,
        present: Boolean,
    ): MaxConsentState = engine.refreshConsent(configuration, present)

    /**
     * Displays the configured privacy options when [privacyOptionsAvailable] is true.
     * Opening the form pauses ad requests and invalidates cached ads. Wait for [canRequestAds]
     * before requesting replacements.
     */
    override suspend fun showPrivacyOptions(): MaxConsentState = engine.showPrivacyOptions()

    /**
     * Clears UMP state for development. Recreate the process to test startup again.
     * Throws [IllegalStateException] while a form owns presentation or MAX manages consent.
     */
    override suspend fun resetConsentForTesting(): Unit = engine.resetConsent()

    override suspend fun trackingAuthorization(): MaxTrackingAuthorization =
        engine.onMain { trackingAuthorization() }

    override suspend fun requestTrackingAuthorization(): MaxTrackingAuthorization =
        engine.requestTrackingAuthorization()

    override suspend fun updateRequestSettings(settings: MaxRequestSettings): MaxRequestSettingsResult =
        engine.updateRequestSettings(settings)

    override suspend fun updatePrivacy(privacy: MaxPrivacy): Unit = engine.updatePrivacy(privacy)

    override suspend fun updatePublisherId(userIdentifier: String?): Unit =
        engine.updatePublisherId(userIdentifier)

    override suspend fun setMuted(muted: Boolean): Unit = engine.updateMuted(muted)

    override suspend fun sdkVersion(): String = engine.onMain { sdkVersion }

    override suspend fun showCreativeDebugger(): Boolean = engine.onMain {
        if (state.value !is MaxInitializationState.Ready || !hasPresentationHost) return@onMain false
        showCreativeDebugger()
        true
    }

    override suspend fun mediatedNetworks(): List<MaxMediatedNetwork> = engine.onMain { mediatedNetworks() }

    override suspend fun showMediationDebugger(): Boolean = engine.onMain {
        if (state.value !is MaxInitializationState.Ready || !hasPresentationHost) return@onMain false
        showMediationDebugger()
        true
    }

    override suspend fun openFullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxFullScreenControl = fullScreen(format, placement, policy, onEvent)

    override suspend fun openBanner(
        placement: MaxPlacement,
        configuration: MaxBannerConfiguration,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxBannerControl = createBannerController(placement, configuration, onEvent, ::createManagedBannerHandle)

    override suspend fun openNativeFeed(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        retention: MaxNativeRetentionPolicy,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession = nativeFeeds.open(placement, policy, retention, onEvent = onEvent)

    override suspend fun openNativeFeedControl(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        retention: MaxNativeRetentionPolicy,
        sessionKey: String?,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession = if (sessionKey == null) {
        openNativeFeed(placement, policy, retention, onEvent)
    } else {
        nativeFeeds.session(sessionKey, placement, policy, retention, onEvent = onEvent)
    }

    /**
     * Opens a controller for one full-screen ad unit. Call [MaxFullScreenAd.load] to preload
     * and [MaxFullScreenAd.close] when finished. Only one controller can own a native format
     * and ad unit at a time.
     *
     * For [MaxFormat.RewardedInterstitial], use a MAX Rewarded unit and present a dismissible
     * introduction in the host before showing the ad.
     */
    public suspend fun fullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy = MaxPreloadPolicy.forFormat(format),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxFullScreenAd = engine.fullScreen(format, placement, policy, onEvent = onEvent)

    /** Opens a full-screen controller with a custom delay multiplier and maximum retry delay. */
    public suspend fun fullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy,
        retryBackoff: MaxRetryBackoff,
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxFullScreenAd = engine.fullScreen(format, placement, policy, retryBackoff, onEvent)

    /** Forwards an event from an SDK-owned platform view into the process-wide event stream. */
    @MaxPlatformViewApi
    public fun reportPlatformEvent(event: MaxAdEvent): Unit = engine.emit(event)

    internal fun reportAdRequest(request: MaxAdRequest) = engine.request(request)

    internal fun reportLoadMeasurement(load: MaxLoadMeasurement) = engine.measure(load)

    internal fun startLoad(placement: String, format: MaxFormat, attempt: Int, origin: MaxLoadOrigin, adUnitId: String, tag: String? = null) =
        engine.startLoad(placement, format, attempt, origin, tag, adUnitId)
    internal fun finishLoad(trace: MaxLoadTrace, result: MaxLoadResult, ad: MaxAdInfo? = null) = engine.finishLoad(trace, result, ad)
    internal fun platformAdUnit(ids: MaxAdUnitIds): String = maxPlatform().adUnitId(ids)
    internal fun expireInventory(placement: String, format: MaxFormat) = engine.expireInventory(placement, format)
    internal fun nextInstanceId(): Long = engine.nextInstanceId()

    override val inventoryRevision: StateFlow<Long> get() = engine.inventoryRevision
}

/** Registration returned by [MaxAds.addRevenueListener]. Each call registers a separate listener. */
public class MaxRevenueSubscription internal constructor(private val unsubscribe: suspend () -> Unit) {
    /** Removes this listener from future revenue deliveries. Safe to call more than once. */
    public suspend fun close(): Unit = unsubscribe()
}

/** Marks integration hooks reserved for SDK view implementations. */
@RequiresOptIn(message = "This API is for the SDK platform view and Compose modules.")
public annotation class MaxPlatformViewApi

internal class MaxEngine(
    private val getPlatform: () -> MaxPlatform,
    internal val dispatcher: CoroutineDispatcher,
    internal val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val initialization = MutableStateFlow<MaxInitializationState>(MaxInitializationState.Idle)
    private val consentState = MutableStateFlow(MaxConsentState())
    private val permission = MutableStateFlow(false)
    private val adapters = MutableStateFlow<MaxAdapterStartup>(MaxAdapterStartup.Idle)
    private val privacyEntry = MutableStateFlow(false)
    private val inventory = MutableStateFlow(0L)
    private val publisher = MutableStateFlow(MaxPublisherInfo())
    private val adRequests = MutableSharedFlow<MaxAdRequest>(extraBufferCapacity = 64)
    private val revenueListeners = mutableMapOf<Any, (MaxAdEvent.Paid) -> Unit>()
    private val traces = MutableSharedFlow<MaxLoadTelemetry>(extraBufferCapacity = 128)
    private var nextId = 0L
    fun nextInstanceId(): Long = ++nextId
    val loadTelemetry = traces.asSharedFlow()
    private val measurements = MutableSharedFlow<MaxLoadMeasurement>(extraBufferCapacity = 64)
    private val adEvents = MutableSharedFlow<MaxAdEvent>(extraBufferCapacity = 64)
    val state = initialization.asStateFlow()
    val consent = consentState.asStateFlow()
    val canRequestAds = permission.asStateFlow()
    val events = adEvents.asSharedFlow()
    val loadMeasurements = measurements.asSharedFlow()
    val adapterStartup = adapters.asStateFlow()
    val privacyOptionsAvailable = privacyEntry.asStateFlow()
    val inventoryRevision = inventory.asStateFlow()
    val publisherInfo = publisher.asStateFlow()
    val requests = adRequests.asSharedFlow()
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var initializing: CompletableDeferred<MaxInitializationState>? = null
    // Once handed to MAX, a timeout cannot make another initialization safe.
    private var nativeStartup: CompletableDeferred<MaxInitializationState.Ready>? = null
    private class TrackingOperation {
        val result = CompletableDeferred<MaxTrackingAuthorization>()
        val waiters = mutableSetOf<Job>()
        var handedOff = false
        var worker: Job? = null
    }
    private var trackingOperation: TrackingOperation? = null
    private var initializedConfig: Pair<MaxConfiguration, MaxStartupOptions>? = null
    private var startupWaiters = mutableSetOf<Job>()
    private var managedConsent = false
    private var privacyFormOpen = false
    private var successfulRefresh: Pair<MaxConsentConfiguration, Boolean>? = null
    private var consentOperation: CompletableDeferred<MaxConsentState>? = null
    private var consentFormClaim: CompletableDeferred<MaxConsentState>? = null
    private val controllers = mutableMapOf<Pair<MaxFormat, String>, MaxFullScreenAd>()
    var showing: MaxFullScreenAd? = null
    private val managedStartupOpen get() = managedConsent && initializing != null && state.value !is MaxInitializationState.Ready
    val presentationBusy get() = showing != null || consentFormClaim != null || trackingBusy() || managedStartupOpen

    private fun trackingBusy(): Boolean {
        val operation = trackingOperation ?: return false
        // A timed-out waiter cannot dismiss ATT. A definitive system status can
        // release the slot even if the native completion never reached the app.
        if (operation.result.isCompleted && getPlatform().trackingAuthorization() != MaxTrackingAuthorization.NotDetermined) {
            trackingOperation = null
            return false
        }
        return true
    }
    var clickSequence: Long = 0
        private set
    private var consentRequired = false
    private var testModeRequired = false
    private var sdkMuted = false
    private var presentationMuted: Boolean? = null

    suspend fun updateMuted(muted: Boolean): Unit = onMain {
        sdkMuted = muted
        setMuted(presentationMuted ?: sdkMuted)
    }

    fun applyPresentationMute(platform: MaxPlatform, muted: Boolean?) {
        if (presentationMuted == null && muted == null) return
        presentationMuted = muted
        platform.setMuted(muted ?: sdkMuted)
    }

    val canLoad: Boolean get() = permission.value

    private fun updatePermission(consentAllowed: Boolean = consent.value.canRequestAds) {
        val previous = permission.value
        val ready = state.value as? MaxInitializationState.Ready
        val allowed = ready != null && (!testModeRequired || ready.testModeEnabled) && !privacyFormOpen &&
            !privacyWrites.needsRepair && !publisherNeedsRepair &&
            (!consentRequired || consentAllowed)
        if (previous == allowed) return
        permission.value = allowed
        if (!allowed) invalidateInventory()
    }

    private val privacyWrites = MaxPrivacyWrites()
    // Synchronous observers may submit another change during publication.
    private val settingsMutex = Mutex()
    private var publisherNeedsRepair = false
    internal var inventoryChanging = false
        private set

    private fun invalidateInventory(committedPublisher: MaxPublisherInfo? = null) {
        // Block synchronous observers from claiming old inventory. A revision
        // observer can immediately request new inventory using the committed ID.
        inventoryChanging = true
        try {
            controllers.values.toList().forEach { it.invalidateInventory() }
            if (committedPublisher != null) publisher.value = committedPublisher
        } finally {
            inventoryChanging = false
        }
        inventory.value++
    }

    private fun settingsFailure(): String = when {
        privacyWrites.needsRepair -> privacyWrites.repairMessage()
        publisherNeedsRepair -> "MAX could not restore the publisher ID. Supply the current publisher ID again."
        else -> "MAX could not apply all requested settings."
    }

    private suspend fun applySettings(platform: MaxPlatform, settings: MaxRequestSettings): Boolean = settingsMutex.withLock {
        check(!inventoryChanging) { "An inventory change is already in progress." }
        val privacy = settings.privacy
        val writePrivacy = privacy != null && (privacyWrites.needsRepair || platform.privacySnapshot().let {
            privacy.hasUserConsent != null && privacy.hasUserConsent != it.hasUserConsent ||
                privacy.doNotSell != null && privacy.doNotSell != it.doNotSell
        })
        val previous = publisher.value
        val change = settings.publisher
        val writePublisher = change != null && (publisherNeedsRepair || change.value != previous.userIdentifier)
        val invalidate = writePrivacy || writePublisher
        val revision = inventory.value
        fun applyRemaining() {
            var publisherAttempted = false
            try {
                settings.muted?.let { platform.setMuted(presentationMuted ?: it) }
                if (writePublisher) {
                    publisherAttempted = true
                    platform.setPublisherId(checkNotNull(change).value)
                    publisherNeedsRepair = false
                }
                settings.muted?.let { sdkMuted = it }
            } catch (failure: Exception) {
                if (publisherAttempted) {
                    publisherNeedsRepair = runCatching { platform.setPublisherId(previous.userIdentifier) }.isFailure
                }
                if (settings.muted != null) {
                    runMaxSafely("Could not restore the previous mute setting.") {
                        platform.setMuted(presentationMuted ?: sdkMuted)
                    }
                }
                throw failure
            }
        }
        var committedPublisher: MaxPublisherInfo? = null
        inventoryChanging = invalidate
        try {
            if (writePrivacy) privacyWrites.apply(platform, checkNotNull(privacy), ::applyRemaining)
            else applyRemaining()
            if (writePublisher) committedPublisher = previous.copy(userIdentifier = checkNotNull(change).value)
        } finally {
            if (invalidate) {
                if (privacyWrites.needsRepair || publisherNeedsRepair) updatePermission()
                if (inventory.value == revision) invalidateInventory(committedPublisher)
            }
        }
        if (invalidate) updatePermission()
        invalidate
    }

    suspend fun updateRequestSettings(settings: MaxRequestSettings): MaxRequestSettingsResult = onMain {
        if (state.value !is MaxInitializationState.Ready) return@onMain MaxRequestSettingsResult.NotInitialized
        val revision = inventory.value
        try {
            MaxRequestSettingsResult.Applied(applySettings(this, settings))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MaxRequestSettingsResult.Failed(inventory.value != revision, MaxAdError(
                MaxAdErrorKind.Configuration, settingsFailure(),
            ))
        }
    }

    suspend fun updatePublisherId(userIdentifier: String?): Unit = onMain {
        applySettings(this, MaxRequestSettings(publisher = MaxPublisherIdUpdate(userIdentifier)))
    }

    suspend fun updatePrivacy(privacy: MaxPrivacy): Unit = onMain {
        applySettings(this, MaxRequestSettings(privacy = privacy))
    }

    suspend fun addRevenueListener(listener: (MaxAdEvent.Paid) -> Unit): MaxRevenueSubscription {
        val token = Any()
        val subscription = MaxRevenueSubscription {
            withContext(NonCancellable) {
                withContext(dispatcher) { revenueListeners.remove(token) }
            }
        }
        try {
            withContext(dispatcher) { revenueListeners[token] = listener }
            return subscription
        } catch (cancelled: CancellationException) {
            // Registration may have completed on main before the caller receives its handle.
            subscription.close()
            throw cancelled
        }
    }

    fun request(request: MaxAdRequest) {
        adRequests.tryEmit(request)
    }

    suspend fun <T> onMain(action: suspend MaxPlatform.() -> T): T =
        withContext(dispatcher) { getPlatform().action() }

    fun emit(event: MaxAdEvent) {
        if (event is MaxAdEvent.Clicked) {
            clickSequence++
        }
        MaxLogger.d("Ad event: ${event::class.simpleName}.")
        emitDiagnostic(adEvents, event)
        if (event is MaxAdEvent.Paid) revenueListeners.values.toList().forEach { listener ->
            runCatching { listener(event) }.onFailure { MaxLogger.w("Revenue listener failed.", it) }
        }
    }

    // Bound both the wait and the number of suspended emissions. Direct listeners never wait for diagnostics.
    private val pendingDeliveries = kotlinx.coroutines.sync.Semaphore(64)

    fun emitDiagnostic(stream: MutableSharedFlow<MaxAdEvent>, event: MaxAdEvent) {
        if (stream.tryEmit(event)) return
        if ((event is MaxAdEvent.Paid || event is MaxAdEvent.RewardEarned) && pendingDeliveries.tryAcquire()) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (withTimeoutOrNull(5.seconds) { stream.emit(event) } == null) {
                        MaxLogger.w("A diagnostic subscriber stalled. Use a direct callback for rewards or revenue.")
                    }
                } finally {
                    pendingDeliveries.release()
                }
            }
        } else {
            MaxLogger.w("The diagnostic event buffer is full. An event was dropped.")
        }
    }

    fun startLoad(placement: String, format: MaxFormat, attempt: Int, origin: MaxLoadOrigin, tag: String?, adUnitId: String): MaxLoadTrace {
        MaxLogger.d("$format load attempt $attempt started ($origin).")
        val request = MaxLoadAttempt(nextInstanceId(), placement, format, attempt, origin, tag, adUnitId)
        traces.tryEmit(MaxLoadTelemetry.Started(request))
        return MaxLoadTrace(request)
    }

    fun finishLoad(trace: MaxLoadTrace, result: MaxLoadResult, ad: MaxAdInfo? = null) {
        MaxLogger.d("${trace.request.format} load attempt ${trace.request.attempt} finished: ${result::class.simpleName}.")
        traces.tryEmit(MaxLoadTelemetry.Finished(trace.request, result, trace.startedAt.elapsedNow().inWholeMilliseconds, ad))
    }

    fun expireInventory(placement: String, format: MaxFormat) {
        traces.tryEmit(MaxLoadTelemetry.InventoryExpired(placement, format))
    }

    fun measure(load: MaxLoadMeasurement) {
        measurements.tryEmit(load)
    }

    suspend fun initialize(
        requested: MaxConfiguration,
        requestedOptions: MaxStartupOptions = MaxStartupOptions(),
    ): MaxInitializationState = onMain {
        val config = requested.copy(
            testDeviceAdvertisingIds = requested.testDeviceAdvertisingIds.toList(),
            publisher = requested.publisher.copy(segments = requested.publisher.segments.mapValues { it.value.toList() }),
            consent = requested.consent.copy(testDeviceHashedIds = requested.consent.testDeviceHashedIds.toList()),
        )
        val options = requestedOptions.copy(
            adUnits = requestedOptions.adUnits.distinct(),
            initializationHooks = requestedOptions.initializationHooks.toList(),
            suspendingInitializationHooks = requestedOptions.suspendingInitializationHooks.toList(),
        )
        val startup = config to options.copy(initializationHooks = emptyList(), suspendingInitializationHooks = emptyList())
        if (coroutineContext[MaxInitializationHookContext.Key] != null) return@onMain state.value
        if (initializedConfig != null && initializedConfig != startup) {
            return@onMain MaxInitializationState.Failed(MaxAdError(
                MaxAdErrorKind.Configuration, "MAX is already initializing or initialized with a different configuration.",
            ))
        }
        if (state.value is MaxInitializationState.Ready) return@onMain state.value
        val caller = checkNotNull(coroutineContext[Job])
        initializing?.let { ongoing ->
            val joined = startupWaiters
            joined.add(caller)
            try {
                return@onMain ongoing.await()
            } finally {
                joined.remove(caller)
            }
        }

        val waiters = mutableSetOf(caller)
        startupWaiters = waiters
        fun startupOwned() = nativeStartup != null || waiters.any { it.isActive }
        val result = CompletableDeferred<MaxInitializationState>()
        initializedConfig = startup
        initializing = result
        scope.launch {
            fun complete(status: MaxInitializationState) {
                if (initializing !== result) return
                when (status) {
                    is MaxInitializationState.Failed -> MaxLogger.w("Initialization failed: ${status.error.kind}.")
                    is MaxInitializationState.Ready -> MaxLogger.i("MAX initialization is ready.")
                    else -> Unit
                }
                initializing = null
                if (status is MaxInitializationState.Failed && nativeStartup == null) {
                    initializedConfig = null
                    managedConsent = false
                    updatePrivacyEntry(this@onMain)
                }
                initialization.value = status
                updatePermission()
                result.complete(status)
            }

            suspend fun hasManagedHost(): Boolean {
                if (!managedConsent || awaitMaxHost(MaxCallbackTimeouts.consentHost) { hasPresentationHost }) return true
                complete(MaxInitializationState.Failed(MaxAdError(
                    MaxAdErrorKind.NoHost, "A foreground presenter is required for MAX consent.",
                )))
                return false
            }

            try {
                if (nativeStartup == null) {
                    // Validate before consent UI, hooks or native initialization have side effects.
                    privacyWrites.requireRepairValues(config.privacy)
                    options.adUnits.forEach { adUnitId(it) }
                    if (options.managedConsent != null && config.consent.mode != MaxConsentMode.AppManaged) {
                        complete(MaxInitializationState.Failed(MaxAdError(
                            MaxAdErrorKind.Configuration, "Select AppManaged mode when MAX owns the consent flow.",
                        )))
                        return@launch
                    }
                    testModeRequired = options.requireTestMode
                    if (options.managedConsent != null && presentationBusy) {
                        complete(MaxInitializationState.Failed(MaxAdError(MaxAdErrorKind.Busy, "Another presentation is in progress.")))
                        return@launch
                    }
                    managedConsent = options.managedConsent != null
                    if (!hasManagedHost()) return@launch
                    consentRequired = config.consent.mode != MaxConsentMode.AppManaged
                    if (consentRequired) {
                        initialization.value = MaxInitializationState.GatheringConsent
                        options.notify(MaxInitializationPhase.BeforeConsent, config)
                        val current = startupConsent(this@onMain, config.consent, options.startFromStoredConsent, ::startupOwned)
                        if (!current.canRequestAds || current.blocksStartup(options)) {
                            complete(MaxInitializationState.Failed(current.error ?: MaxAdError(
                                MaxAdErrorKind.Consent, "Privacy consent does not currently allow ad requests.",
                            )))
                            return@launch
                        }
                    }
                    initialization.value = MaxInitializationState.Initializing
                    options.notify(MaxInitializationPhase.BeforeSdk, config)
                    // A suspending hook can outlive the foreground Activity or scene.
                    if (!hasManagedHost()) return@launch
                    if (consentRequired && (!options.startFromStoredConsent || privacyFormOpen)) {
                        awaitConsentOperations()
                    }
                    // A stored-consent refresh can revoke permission while a host hook is suspended.
                    if (!startupOwned()) {
                        complete(MaxInitializationState.Failed(MaxAdError(
                            MaxAdErrorKind.Closed, "All initialization callers left before MAX startup.",
                        )))
                        return@launch
                    }
                    if (consentRequired && (!consent.value.canRequestAds || consent.value.blocksStartup(options))) {
                        complete(MaxInitializationState.Failed(consent.value.error ?: MaxAdError(
                            MaxAdErrorKind.Consent, "Privacy consent changed before MAX initialization.",
                        )))
                        return@launch
                    }
                    val callback = CompletableDeferred<MaxInitializationState.Ready>()
                    privacyWrites.apply(this@onMain, config.privacy) {
                        start(config, options) { ready -> callback.complete(ready) }
                    }
                    // Commit common state only when MAX has accepted the request.
                    nativeStartup = callback
                    publisherNeedsRepair = false
                    publisher.value = config.publisher
                    sdkMuted = config.muted
                }
                initialization.value = MaxInitializationState.Initializing
                val pending = checkNotNull(nativeStartup)
                // MAX-managed startup may present interactive consent; never time out that UI.
                val ready = if (managedConsent) pending.await() else {
                    withTimeoutOrNull(MaxCallbackTimeouts.initialization) { pending.await() }
                }
                if (ready == null) {
                    complete(MaxInitializationState.Failed(MaxAdError(
                        MaxAdErrorKind.Timeout, "MAX initialization did not report back in time. Retry with the same configuration.",
                    )))
                    return@launch
                }
                if (managedConsent) {
                    consentState.value = readConsent(this@onMain)
                    updatePrivacyEntry(this@onMain)
                }
                awaitAdapters(this@onMain, config.adapterStartupWait)
                initialization.value = ready
                updatePermission()
                options.notify(MaxInitializationPhase.AfterSdk, config)
                complete(ready)
            } catch (missing: MissingMaxAdUnitId) {
                complete(MaxInitializationState.Failed(missing.toAdError()))
            } catch (_: Exception) {
                complete(MaxInitializationState.Failed(MaxAdError(
                    MaxAdErrorKind.Configuration, if (privacyWrites.needsRepair) privacyWrites.repairMessage()
                    else "MAX initialization could not be started. Check the app integration.",
                )))
            }
        }
        try {
            result.await()
        } finally {
            waiters.remove(caller)
        }
    }

    // A local timeout or a missing presenter is not a completed UMP refresh.
    private fun MaxConsentState.blocksStartup(options: MaxStartupOptions): Boolean =
        !options.startFromStoredConsent && (error?.kind == MaxAdErrorKind.Timeout || error?.kind == MaxAdErrorKind.NoHost)

    private suspend fun awaitConsentOperations() {
        while (true) {
            val pending = consentFormClaim ?: consentOperation ?: return
            pending.await()
        }
    }

    private suspend fun startupConsent(
        platform: MaxPlatform,
        config: MaxConsentConfiguration,
        allowStoredConsent: Boolean,
        startupOwned: () -> Boolean,
    ): MaxConsentState {
        platform.validateConsentConfiguration(config)?.let { error ->
            return consent.value.copy(canRequestAds = false, error = error)
        }
        val present = config.mode == MaxConsentMode.GatherBeforeInitialize
        val joined = consentFormClaim != null || consentOperation != null
        awaitConsentOperations()
        val completed = successfulRefresh
        if (completed?.first == consentParameters(config) && (!present || completed.second) &&
            (joined || consent.value.canRequestAds)
        ) {
            return consent.value
        }
        val requested = CompletableDeferred<Unit>()
        val refresh = scope.async(start = CoroutineStart.UNDISPATCHED) {
            refreshConsent(config, present, startupOwned) { requested.complete(Unit) }
        }
        // Stored permission is valid for this launch only after the native info request begins.
        select<Unit> {
            refresh.onAwait { }
            requested.onAwait { }
        }
        if (!requested.isCompleted) return refresh.await().copy(canRequestAds = false)
        if (refresh.isCompleted) return refresh.await()
        val cached = readConsent(platform)
        if (allowStoredConsent && cached.canRequestAds && platform.trackingAuthorization() != MaxTrackingAuthorization.NotDetermined) {
            consentState.value = cached
            updatePrivacyEntry(platform)
            return cached
        }
        return refresh.await()
    }

    private suspend fun awaitAdapters(platform: MaxPlatform, timeout: Duration) {
        fun read() = runCatching { platform.mediatedNetworks() }.getOrDefault(emptyList())
        fun stillStarting(networks: List<MaxMediatedNetwork>) =
            networks.any { it.initializationStatus == MaxAdapterStatus.Initializing }

        var networks = read()
        val timedOut = if (stillStarting(networks) && timeout.isPositive()) {
            withTimeoutOrNull(timeout) {
                while (stillStarting(networks)) {
                    adapters.value = MaxAdapterStartup.Waiting(networks)
                    delay(250)
                    networks = read()
                }
            } == null
        } else {
            false
        }
        adapters.value = MaxAdapterStartup.Finished(networks, timedOut)
        // Readiness has its own budget. Keep the reported network statuses fresh for late adapters.
        if (stillStarting(networks) && timeout < 30.seconds) {
            scope.launch {
                withTimeoutOrNull(30.seconds - timeout) {
                    while (stillStarting(networks)) {
                        delay(250)
                        networks = read()
                        adapters.value = MaxAdapterStartup.Finished(networks, timedOut)
                    }
                }
            }
        }
    }

    suspend fun refreshConsent(
        config: MaxConsentConfiguration,
        present: Boolean,
        mayPresent: () -> Boolean = { true },
        onInfoRequested: (() -> Unit)? = null,
    ): MaxConsentState =
        runConsent(recordRefresh = consentParameters(config) to present, presentsForm = present, infoUpdate = true) { beginInfo, infoUpdated, handoff, complete ->
            if (managedConsent) {
                complete(MaxAdError(MaxAdErrorKind.Configuration, "MAX manages consent for this SDK session."))
            } else {
                val error = validateConsentConfiguration(config)
                when {
                    error != null -> complete(error)
                    consentInfoRequiresHost && !awaitMaxHost(MaxCallbackTimeouts.consentHost) { hasPresentationHost } ->
                        complete(MaxAdError(MaxAdErrorKind.NoHost, "A foreground presenter is required for UMP."))
                    else -> {
                        beginInfo()
                        updateConsent(config) { error ->
                            scope.launch {
                                if (!infoUpdated()) return@launch
                                try {
                                    when {
                                        error != null || !present -> complete(error)
                                        !awaitMaxHost(MaxCallbackTimeouts.consentHost) { hasPresentationHost } ->
                                            complete(MaxAdError(MaxAdErrorKind.NoHost, "A foreground presenter is required for the consent form."))
                                        !mayPresent() -> complete(MaxAdError(
                                            MaxAdErrorKind.Closed, "All initialization callers left before consent presentation.",
                                        ))
                                        handoff() -> presentConsentForm(complete)
                                    }
                                } catch (_: Exception) {
                                    complete(MaxAdError(MaxAdErrorKind.Consent, "The consent form could not be presented."))
                                }
                            }
                        }
                        onInfoRequested?.invoke()
                    }
                }
            }
        }

    suspend fun showPrivacyOptions(): MaxConsentState = runConsent(presentsForm = true) { _, _, handoff, complete ->
        when {
            managedConsent && (state.value !is MaxInitializationState.Ready || !managedPrivacyOptionsAvailable()) ->
                complete(MaxAdError(MaxAdErrorKind.Consent, "MAX privacy options are unavailable."))
            !awaitMaxHost(MaxCallbackTimeouts.consentHost) { hasPresentationHost } ->
                complete(MaxAdError(MaxAdErrorKind.NoHost, "A foreground presenter is required for privacy options."))
            handoff() -> {
                if (managedConsent) {
                    showManagedPrivacyOptions(complete)
                } else {
                    showPrivacyOptions(complete)
                }
            }
        }
    }

    suspend fun requestTrackingAuthorization(): MaxTrackingAuthorization = onMain {
        val current = trackingAuthorization()
        if (current != MaxTrackingAuthorization.NotDetermined || !trackingPromptAvailable) return@onMain current
        val operation = trackingOperation ?: run {
            if (presentationBusy) return@onMain current
            TrackingOperation().also { trackingOperation = it }
        }
        val caller = checkNotNull(coroutineContext[Job])
        operation.waiters.add(caller)
        try {
            if (operation.worker == null) {
                operation.worker = scope.launch { runTrackingPrompt(operation) }
            }
            operation.result.await()
        } finally {
            operation.waiters.remove(caller)
            if (!operation.handedOff && operation.waiters.isEmpty() && trackingOperation === operation) {
                trackingOperation = null
                operation.worker?.cancel()
            }
        }
    }

    private suspend fun MaxPlatform.runTrackingPrompt(operation: TrackingOperation) {
        fun finish(status: MaxTrackingAuthorization) {
            if (trackingOperation === operation) trackingOperation = null
            operation.result.complete(status)
        }
        try {
            val foreground = awaitMaxHost(MaxCallbackTimeouts.trackingForeground) { trackingForeground }
            val current = trackingAuthorization()
            if (!foreground || current != MaxTrackingAuthorization.NotDetermined || operation.waiters.none { it.isActive }) {
                finish(current)
                return
            }
            // After handoff ATT owns the slot, even if every waiting caller leaves.
            operation.handedOff = true
            requestTrackingAuthorization { value -> scope.launch { finish(value) } }
            if (withTimeoutOrNull(MaxCallbackTimeouts.trackingPrompt) { operation.result.await() } == null) {
                val status = trackingAuthorization()
                if (status == MaxTrackingAuthorization.NotDetermined) operation.result.complete(status) else finish(status)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            finish(trackingAuthorization())
        }
    }

    private fun readConsent(platform: MaxPlatform): MaxConsentState = runCatching { platform.consentState() }
        .getOrElse { MaxConsentState(error = MaxAdError(MaxAdErrorKind.Consent, "Privacy status is unavailable.")) }

    private fun updatePrivacyEntry(platform: MaxPlatform) {
        privacyEntry.value = if (managedConsent) {
            runCatching { platform.managedPrivacyOptionsAvailable() }.getOrDefault(false)
        } else {
            consent.value.privacyOptions == MaxPrivacyOptionsStatus.Required
        }
    }

    private fun consentParameters(config: MaxConsentConfiguration): MaxConsentConfiguration = config.copy(
        mode = MaxConsentMode.GatherBeforeInitialize,
        testDeviceHashedIds = config.testDeviceHashedIds.toList(),
    )

    private fun publishConsent(snapshot: MaxConsentState) {
        // Revocation must also apply to a show() invoked directly by a consent observer.
        if (!snapshot.canRequestAds && consentRequired) updatePermission(consentAllowed = false)
        consentState.value = snapshot
    }

    private suspend fun runConsent(
        recordRefresh: Pair<MaxConsentConfiguration, Boolean>? = null,
        presentsForm: Boolean = false,
        infoUpdate: Boolean = false,
        operation: suspend MaxPlatform.(beginInfo: () -> Unit, infoUpdated: () -> Boolean, handoff: () -> Boolean, complete: (MaxAdError?) -> Unit) -> Unit,
    ): MaxConsentState = onMain {
        if (consentFormClaim != null || (presentsForm && presentationBusy)) return@onMain consent.value.copy(
            error = MaxAdError(MaxAdErrorKind.Busy, "Another presentation is in progress."),
        )
        // Claim before waiting for an info-only operation, so a second tap cannot queue another form.
        val caller = coroutineContext
        val result = CompletableDeferred<MaxConsentState>()
        val claim = if (presentsForm) result.also { consentFormClaim = it } else null
        var started = false
        var phaseEnded = false
        var handedOff = false
        var watchdog: Job? = null

        fun reconcile() {
            // Native state is authoritative even for a superseded callback; its error is not.
            publishConsent(readConsent(this@onMain).copy(error = consent.value.error))
            updatePrivacyEntry(this@onMain)
            updatePermission()
        }
        fun complete(error: MaxAdError?) {
            scope.launch {
                reconcile()
                if (consentOperation !== result) return@launch
                watchdog?.cancel()
                val snapshot = readConsent(this@onMain).let { it.copy(error = error ?: it.error) }
                if (snapshot.error != null) MaxLogger.w("Privacy operation finished with ${snapshot.error.kind}.")
                else MaxLogger.d("Privacy operation completed.")
                publishConsent(snapshot)
                // Privacy options change the choice, not the parameters of the last info request.
                successfulRefresh = (recordRefresh ?: successfulRefresh).takeIf { snapshot.error == null }
                privacyFormOpen = false
                updatePrivacyEntry(this@onMain)
                updatePermission()
                consentOperation = null
                if (claim != null && consentFormClaim === claim) consentFormClaim = null
                result.complete(snapshot)
            }
        }
        fun canContinue(): Boolean {
            reconcile()
            if (consentOperation !== result) return false
            if (caller[Job]?.isActive == false) {
                complete(MaxAdError(MaxAdErrorKind.Consent, "The privacy operation was cancelled before presentation."))
                return false
            }
            return true
        }
        fun infoUpdated(): Boolean {
            if (phaseEnded) {
                reconcile()
                return false
            }
            if (!canContinue()) return false
            phaseEnded = true
            watchdog?.cancel()
            return true
        }
        fun handoff(): Boolean {
            if (handedOff || !canContinue()) return false
            if (presentsForm) {
                handedOff = true
                privacyFormOpen = true
                updatePermission()
            }
            return true
        }
        try {
            while (consentOperation != null) consentOperation?.await()
            caller.ensureActive()
            started = true
            consentOperation = result
            operation({
                check(infoUpdate && watchdog == null)
                watchdog = scope.launch {
                    delay(MaxCallbackTimeouts.consentInfo)
                    // Claim the timeout before queuing completion so a simultaneous
                    // info callback cannot hand off a form that the timeout would unlock.
                    phaseEnded = true
                    complete(MaxAdError(MaxAdErrorKind.Timeout, "UMP consent information did not report back in time."))
                }
            }, ::infoUpdated, ::handoff, ::complete)
            result.await()
        } catch (cancelled: CancellationException) {
            // Only native completion can release a presented form. Cancelling its caller
            // cannot dismiss the UI, even if the app stays in the background for minutes.
            throw cancelled
        } catch (_: Exception) {
            complete(MaxAdError(MaxAdErrorKind.Consent, "The privacy operation could not start. Check UMP integration."))
            result.await()
        } finally {
            if (!started && claim != null && consentFormClaim === claim) {
                consentFormClaim = null
                result.complete(consent.value)
            }
            // Cancellation while waiting for a host has no native callback or handoff to release this operation.
            if (started && caller[Job]?.isActive == false && watchdog == null && !handedOff) {
                complete(MaxAdError(MaxAdErrorKind.Consent, "The privacy operation was cancelled before presentation."))
            }
        }
    }

    suspend fun resetConsent(): Unit = onMain {
        check(consentFormClaim == null) { "A privacy form operation is already in progress." }
        while (consentOperation != null) consentOperation?.await()
        check(consentFormClaim == null) { "A privacy form operation is already in progress." }
        check(!managedConsent) { "Reset MAX-managed consent by reinstalling the test app." }
        this@onMain.resetConsent()
        successfulRefresh = null
        publishConsent(readConsent(this@onMain))
        updatePrivacyEntry(this@onMain)
        updatePermission()
    }

    suspend fun fullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy,
        retryBackoff: MaxRetryBackoff = MaxRetryBackoff(),
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxFullScreenAd {
        retryBackoff.validate(policy.retryDelay)
        var opened: MaxFullScreenAd? = null
        try {
            return onMain {
                require(format != MaxFormat.Banner && format != MaxFormat.Native) { "Expected a full-screen format." }
                val nativeFormat = if (format == MaxFormat.RewardedInterstitial) MaxFormat.Rewarded else format
                val unitId = adUnitId(placement.adUnitIds)
                val key = nativeFormat to unitId
                check(key !in controllers) { "A full-screen controller already owns this format and ad unit." }
                val snapshot = placement.copy(networkExtras = placement.networkExtras.toMap(), localExtras = placement.localExtras.snapshot())
                MaxFullScreenAd(this@MaxEngine, this, format, nativeFormat, unitId, snapshot, policy, onEvent, retryBackoff) {
                    controllers.remove(key)
                }.also {
                    opened = it
                    controllers[key] = it
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { opened?.close() }
            throw cancelled
        }
    }

}

private object MaxInitializationHookContext :
    AbstractCoroutineContextElement(MaxInitializationHookContext.Key) {
    object Key : CoroutineContext.Key<MaxInitializationHookContext>
}

private suspend fun MaxStartupOptions.notify(phase: MaxInitializationPhase, configuration: MaxConfiguration) {
    withContext(MaxInitializationHookContext) {
        initializationHooks.forEach { hook ->
            runCatching { hook.onPhase(phase) }.onFailure { MaxLogger.w("Initialization hook failed during $phase.", it) }
        }
        suspendingInitializationHooks.forEach { hook ->
            runCatching { hook.onPhase(phase, configuration) }.onFailure { MaxLogger.w("Initialization hook failed during $phase.", it) }
        }
    }
}
