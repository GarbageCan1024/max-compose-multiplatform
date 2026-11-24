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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

public object MaxAds : MaxAdManager, MaxConsentControls, MaxPublisherControls, MaxSdkDiagnostics {
    override val consentControls: MaxConsentControls get() = this
    override val publisherControls: MaxPublisherControls get() = this
    override val diagnostics: MaxSdkDiagnostics get() = this
    override val appOpenEnvironment: MaxAppOpenEnvironment = object : MaxAppOpenEnvironment {
        override val dispatcher get() = engine.dispatcher
        override val foreground get() = maxPlatform().foreground
        override val initialization get() = engine.state.value
        override val requestPermission get() = engine.canRequestAds
        override val anotherAdShowing get() = engine.showing != null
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
    public val adInventoryRevision: StateFlow<Long> get() = engine.inventoryRevision
    override val publisherInfo: StateFlow<MaxPublisherInfo> get() = engine.publisherInfo

    public suspend fun initialize(configuration: MaxConfiguration): MaxInitializationState = engine.initialize(configuration)

    override suspend fun initialize(configuration: MaxConfiguration, options: MaxStartupOptions): MaxInitializationState =
        engine.initialize(configuration, options)

    /** Delivers valid MAX revenue events on the main dispatcher while subscribed. */
    public suspend fun addRevenueListener(listener: (MaxAdEvent.Paid) -> Unit): MaxRevenueSubscription =
        engine.addRevenueListener(listener)

    override suspend fun refreshConsent(
        configuration: MaxConsentConfiguration,
        present: Boolean,
    ): MaxConsentState = engine.refreshConsent(configuration, present)

    override suspend fun showPrivacyOptions(): MaxConsentState = engine.showPrivacyOptions()

    /** Development only. Recreate the app process before testing SDK startup again. */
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
    ): MaxBannerControl = openManagedBanner(placement, configuration, onEvent)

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

    /** Use a MAX Rewarded ad unit for [MaxFormat.RewardedInterstitial]. Only show after the host's introduction. */
    public suspend fun fullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy = MaxPreloadPolicy.forFormat(format),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxFullScreenAd = engine.fullScreen(format, placement, policy, onEvent = onEvent)

    public suspend fun fullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy,
        retryBackoff: MaxRetryBackoff,
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxFullScreenAd = engine.fullScreen(format, placement, policy, retryBackoff, onEvent)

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

public class MaxRevenueSubscription internal constructor(private val unsubscribe: suspend () -> Unit) {
    public suspend fun close(): Unit = unsubscribe()
}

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
    private var trackingOperation: CompletableDeferred<MaxTrackingAuthorization>? = null
    private var initializedConfig: Pair<MaxConfiguration, MaxStartupOptions>? = null
    private var appliedPrivacy = MaxPrivacy()
    private var managedConsent = false
    private var managedPrivacyOpen = false
    private var successfulRefresh: Pair<MaxConsentConfiguration, Boolean>? = null
    private var consentOperation: CompletableDeferred<MaxConsentState>? = null
    private var consentFormClaim: Any? = null
    private val controllers = mutableMapOf<Pair<MaxFormat, String>, MaxFullScreenAd>()
    var showing: MaxFullScreenAd? = null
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

    private fun updatePermission() {
        val previous = permission.value
        val ready = state.value as? MaxInitializationState.Ready
        val allowed = ready != null && (!testModeRequired || ready.testModeEnabled) && !managedPrivacyOpen &&
            (!consentRequired || consent.value.canRequestAds)
        if (previous == allowed) return
        permission.value = allowed
        if (!allowed) invalidateInventory()
    }

    private fun invalidateInventory() {
        inventory.value++
        controllers.values.toList().forEach { it.invalidateInventory() }
    }

    suspend fun updateRequestSettings(settings: MaxRequestSettings): MaxRequestSettingsResult = onMain {
        if (state.value !is MaxInitializationState.Ready) return@onMain MaxRequestSettingsResult.NotInitialized
        var invalidate = false
        try {
            settings.privacy?.let { privacy ->
                val updated = MaxPrivacy(
                    privacy.hasUserConsent ?: appliedPrivacy.hasUserConsent,
                    privacy.doNotSell ?: appliedPrivacy.doNotSell,
                )
                if (updated != appliedPrivacy) {
                    invalidate = true
                    setPrivacy(privacy)
                    appliedPrivacy = updated
                }
            }
            settings.publisher?.let {
                if (it.value != publisher.value.userIdentifier) {
                    invalidate = true
                    setPublisherId(it.value)
                    publisher.value = publisher.value.copy(userIdentifier = it.value)
                }
            }
            settings.muted?.let {
                setMuted(presentationMuted ?: it)
                sdkMuted = it
            }
            MaxRequestSettingsResult.Applied(invalidate)
        } catch (_: Exception) {
            MaxRequestSettingsResult.Failed(invalidate, MaxAdError(
                MaxAdErrorKind.Configuration, "MAX could not apply all requested settings.",
            ))
        } finally {
            if (invalidate) invalidateInventory()
        }
    }

    suspend fun updatePublisherId(userIdentifier: String?) = onMain {
        setPublisherId(userIdentifier)
        if (publisher.value.userIdentifier != userIdentifier) {
            publisher.value = publisher.value.copy(userIdentifier = userIdentifier)
            invalidateInventory()
        }
    }

    suspend fun updatePrivacy(privacy: MaxPrivacy): Unit = onMain {
        setPrivacy(privacy)
        val updated = MaxPrivacy(
            privacy.hasUserConsent ?: appliedPrivacy.hasUserConsent,
            privacy.doNotSell ?: appliedPrivacy.doNotSell,
        )
        if (updated != appliedPrivacy) {
            appliedPrivacy = updated
            invalidateInventory()
        }
    }

    suspend fun addRevenueListener(listener: (MaxAdEvent.Paid) -> Unit): MaxRevenueSubscription = onMain {
        val token = Any()
        revenueListeners[token] = listener
        MaxRevenueSubscription { withContext(dispatcher) { revenueListeners.remove(token) } }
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
        if (!adEvents.tryEmit(event)) MaxLogger.w("The diagnostic event buffer is full; an event was dropped.")
        if (event is MaxAdEvent.Paid) revenueListeners.values.toList().forEach { listener ->
            runCatching { listener(event) }.onFailure { MaxLogger.w("Revenue listener failed.", it) }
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
        initializing?.let { return@onMain it.await() }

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
                initialization.value = status
                updatePermission()
                initializing = null
                if (status is MaxInitializationState.Failed && nativeStartup == null) {
                    initializedConfig = null
                    managedConsent = false
                    updatePrivacyEntry(this@onMain)
                }
                result.complete(status)
            }

            try {
                if (nativeStartup == null) {
                    // Validate before consent UI, hooks or native initialization have side effects.
                    options.adUnits.forEach { adUnitId(it) }
                    if (options.managedConsent != null && config.consent.mode != MaxConsentMode.AppManaged) {
                        complete(MaxInitializationState.Failed(MaxAdError(
                            MaxAdErrorKind.Configuration, "Select AppManaged mode when MAX owns the consent flow.",
                        )))
                        return@launch
                    }
                    testModeRequired = options.requireTestMode
                    managedConsent = options.managedConsent != null
                    if (managedConsent && !awaitMaxHost(MaxCallbackTimeouts.consentHost) { hasPresentationHost }) {
                        complete(MaxInitializationState.Failed(MaxAdError(
                            MaxAdErrorKind.NoHost, "A foreground presenter is required for MAX consent.",
                        )))
                        return@launch
                    }
                    consentRequired = config.consent.mode != MaxConsentMode.AppManaged
                    if (consentRequired) {
                        initialization.value = MaxInitializationState.GatheringConsent
                        options.notify(MaxInitializationPhase.BeforeConsent, config)
                        val current = startupConsent(this@onMain, config.consent, options.startFromStoredConsent)
                        if (!current.canRequestAds) {
                            complete(MaxInitializationState.Failed(current.error ?: MaxAdError(
                                MaxAdErrorKind.Consent, "Privacy consent does not currently allow ad requests.",
                            )))
                            return@launch
                        }
                    }
                    initialization.value = MaxInitializationState.Initializing
                    options.notify(MaxInitializationPhase.BeforeSdk, config)
                    // A stored-consent refresh can revoke permission while a host hook is suspended.
                    if (consentRequired && !consent.value.canRequestAds) {
                        complete(MaxInitializationState.Failed(MaxAdError(
                            MaxAdErrorKind.Consent, "Privacy consent changed before MAX initialization.",
                        )))
                        return@launch
                    }
                    updatePrivacy(config.privacy)
                    publisher.value = config.publisher
                    sdkMuted = config.muted
                    val callback = CompletableDeferred<MaxInitializationState.Ready>()
                    nativeStartup = callback
                    start(config, options) { ready -> scope.launch { callback.complete(ready) } }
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
                    MaxAdErrorKind.Configuration, "MAX initialization could not be started. Check the app integration.",
                )))
            }
        }
        result.await()
    }

    private suspend fun startupConsent(
        platform: MaxPlatform,
        config: MaxConsentConfiguration,
        allowStoredConsent: Boolean,
    ): MaxConsentState {
        platform.validateConsentConfiguration(config)?.let { error ->
            return consent.value.copy(canRequestAds = false, error = error)
        }
        val present = config.mode == MaxConsentMode.GatherBeforeInitialize
        val completed = successfulRefresh
        if (completed?.first == consentParameters(config) && (!present || completed.second) && consent.value.canRequestAds) {
            return consent.value
        }
        val requested = CompletableDeferred<Unit>()
        val refresh = scope.async(start = CoroutineStart.UNDISPATCHED) {
            refreshConsent(config, present) { requested.complete(Unit) }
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
                    managedPrivacyOpen = true
                    updatePermission()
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
        trackingOperation?.let { return@onMain it.await() }
        val result = CompletableDeferred<MaxTrackingAuthorization>()
        trackingOperation = result
        scope.launch {
            try {
                val status = if (awaitMaxHost(MaxCallbackTimeouts.trackingForeground) { trackingForeground }) {
                    val callback = CompletableDeferred<MaxTrackingAuthorization>()
                    requestTrackingAuthorization { value -> scope.launch { callback.complete(value) } }
                    withTimeoutOrNull(MaxCallbackTimeouts.trackingPrompt) { callback.await() } ?: trackingAuthorization()
                } else trackingAuthorization()
                result.complete(status)
            } catch (_: Exception) {
                result.complete(trackingAuthorization())
            } finally {
                if (trackingOperation === result) trackingOperation = null
            }
        }
        result.await()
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

    private suspend fun runConsent(
        recordRefresh: Pair<MaxConsentConfiguration, Boolean>? = null,
        presentsForm: Boolean = false,
        infoUpdate: Boolean = false,
        operation: suspend MaxPlatform.(beginInfo: () -> Unit, infoUpdated: () -> Boolean, handoff: () -> Boolean, complete: (MaxAdError?) -> Unit) -> Unit,
    ): MaxConsentState = onMain {
        if (consentFormClaim != null) return@onMain consent.value.copy(
            error = MaxAdError(MaxAdErrorKind.Busy, "A privacy form operation is already in progress."),
        )
        // Claim before waiting for an info-only operation, so a second tap cannot queue another form.
        val claim = if (presentsForm) Any().also { consentFormClaim = it } else null
        val caller = coroutineContext
        val result = CompletableDeferred<MaxConsentState>()
        var started = false
        var phaseEnded = false
        var handedOffAt: TimeMark? = null
        var watchdog: Job? = null
        var abandoned: Job? = null

        fun reconcile() {
            // Native state is authoritative even for a superseded callback; its error is not.
            consentState.value = readConsent(this@onMain).copy(error = consent.value.error)
            updatePrivacyEntry(this@onMain)
            updatePermission()
        }
        fun complete(error: MaxAdError?) {
            scope.launch {
                reconcile()
                if (consentOperation !== result) return@launch
                watchdog?.cancel()
                abandoned?.cancel()
                val snapshot = readConsent(this@onMain).let { it.copy(error = error ?: it.error) }
                if (snapshot.error != null) MaxLogger.w("Privacy operation finished with ${snapshot.error.kind}.")
                else MaxLogger.d("Privacy operation completed.")
                consentState.value = snapshot
                successfulRefresh = recordRefresh?.takeIf { snapshot.error == null }
                managedPrivacyOpen = false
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
            if (!canContinue() || phaseEnded) return false
            phaseEnded = true
            watchdog?.cancel()
            return true
        }
        fun handoff(): Boolean {
            if (!canContinue() || handedOffAt != null) return false
            if (presentsForm) handedOffAt = timeSource.markNow()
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
                    complete(MaxAdError(MaxAdErrorKind.Timeout, "UMP consent information did not report back in time."))
                }
            }, ::infoUpdated, ::handoff, ::complete)
            result.await()
        } catch (cancelled: CancellationException) {
            if (started && consentOperation === result) {
                val handoffTime = handedOffAt
                if (handoffTime != null) {
                    // Caller cancellation cannot dismiss native UI. Keep the slot until callback or backstop.
                    abandoned = scope.launch {
                        delay((MaxCallbackTimeouts.abandonedForm - handoffTime.elapsedNow()).coerceAtLeast(Duration.ZERO))
                        complete(MaxAdError(MaxAdErrorKind.Timeout, "An abandoned privacy form did not report back."))
                    }
                }
                // The info watchdog remains live after cancellation; its late callback cannot present a form.
            }
            throw cancelled
        } catch (_: Exception) {
            complete(MaxAdError(MaxAdErrorKind.Consent, "The privacy operation could not start. Check UMP integration."))
            result.await()
        } finally {
            if (!started && claim != null && consentFormClaim === claim) consentFormClaim = null
            // Cancellation while waiting for a host has no native callback or handoff to release this operation.
            if (started && caller[Job]?.isActive == false && watchdog == null && handedOffAt == null) {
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
        consentState.value = readConsent(this@onMain)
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
