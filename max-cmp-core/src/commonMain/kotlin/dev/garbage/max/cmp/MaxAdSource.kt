package dev.garbage.max.cmp

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Ad admission and diagnostic streams for a host or isolated development UI. */
public interface MaxAdSource {
    public val inventoryRevision: StateFlow<Long> get() = unchangedAdInventory
    public val canRequestAds: StateFlow<Boolean>
    public val events: SharedFlow<MaxAdEvent>
    public val loadTelemetry: SharedFlow<MaxLoadTelemetry>
}

public interface MaxFullScreenControl {
    public val state: StateFlow<MaxLoadState>
    public val events: SharedFlow<MaxAdEvent> get() = noAdEvents
    public suspend fun availability(): MaxFullScreenAvailability =
        MaxFullScreenAvailability(if (state.value is MaxLoadState.Ready) 1 else 0, null)
    public suspend fun load(): MaxLoadState
    public suspend fun load(request: MaxFullScreenRequest): MaxLoadState = load()
    public suspend fun load(request: MaxFullScreenRequest, origin: MaxLoadOrigin): MaxLoadState = load(request)
    public suspend fun cancelPreload()
    public suspend fun show(): MaxShowResult
    public suspend fun show(options: MaxFullScreenShowOptions, onReward: (MaxReward) -> Unit = {}): MaxShowResult =
        show().also { (it as? MaxShowResult.Dismissed)?.reward?.let(onReward) }
    public suspend fun close()
}

public interface MaxBannerControl {
    public val state: StateFlow<MaxLoadState>
    public val events: SharedFlow<MaxAdEvent> get() = noAdEvents
    public suspend fun setVisible(visible: Boolean): Unit = Unit
    public suspend fun load(timeout: Duration = 30.seconds): MaxLoadState
    public suspend fun refresh(timeout: Duration = 30.seconds): MaxLoadState
    /** Accepts a refresh intent owned by the controller. Implementations should retain it across waiter cancellation. */
    public suspend fun enqueueRefresh()
    public suspend fun close()
}

public interface MaxNativeFeedHost {
    public val isCurrent: StateFlow<Boolean>
    public suspend fun updateWindow(window: MaxNativeFeedWindow)
    public suspend fun setActive(active: Boolean)
    public suspend fun close()
}

public interface MaxNativeFeedControl {
    public val status: StateFlow<MaxNativeFeedStatus> get() = activeFeedStatus
    /** A keyed, shared implementation must provide exclusive, revocable host ownership. */
    public suspend fun attachHost(): MaxNativeFeedHost? = null
    public val state: StateFlow<Map<String, MaxNativeSlotState>>
    public suspend fun updateWindow(window: MaxNativeFeedWindow)
    public suspend fun setActive(active: Boolean)
    public suspend fun retryFailed()
    public suspend fun mount(slotId: String, canRender: (MaxNativeLease) -> Boolean = { true }): MaxNativeLease?
    public suspend fun release(slotId: String, lease: MaxNativeLease)
    public suspend fun close()
}

/** Optional operations. Null on a manager means the backend does not expose this capability. */
public interface MaxConsentControls {
    public val consent: StateFlow<MaxConsentState>
    public val privacyOptionsAvailable: StateFlow<Boolean>
    public suspend fun refreshConsent(configuration: MaxConsentConfiguration = MaxConsentConfiguration(), present: Boolean = false): MaxConsentState
    public suspend fun showPrivacyOptions(): MaxConsentState
    public suspend fun resetConsentForTesting()
    public suspend fun updatePrivacy(privacy: MaxPrivacy)
    public suspend fun trackingAuthorization(): MaxTrackingAuthorization
    public suspend fun requestTrackingAuthorization(): MaxTrackingAuthorization
}

public interface MaxPublisherControls {
    public val publisherInfo: StateFlow<MaxPublisherInfo>
    public suspend fun updatePublisherId(userIdentifier: String?)
    public suspend fun updateRequestSettings(settings: MaxRequestSettings): MaxRequestSettingsResult
    public suspend fun setMuted(muted: Boolean)
}

public interface MaxSdkDiagnostics {
    public val adapterStartup: StateFlow<MaxAdapterStartup>
    public val requests: SharedFlow<MaxAdRequest>
    public val loadMeasurements: SharedFlow<MaxLoadMeasurement>
    public suspend fun sdkVersion(): String
    public suspend fun mediatedNetworks(): List<MaxMediatedNetwork>
    public suspend fun showMediationDebugger(): Boolean
    public suspend fun showCreativeDebugger(): Boolean
}

/** Host-facing operations. Native views use the platform factories when using MAX. */
public interface MaxAdManager : MaxAdSource {
    public val nativeFeeds: MaxNativeFeedControls? get() = null
    public val consentControls: MaxConsentControls? get() = null
    public val publisherControls: MaxPublisherControls? get() = null
    public val diagnostics: MaxSdkDiagnostics? get() = null
    public val appOpenEnvironment: MaxAppOpenEnvironment? get() = null
    /** Suspends until another Native session can be admitted. Custom managers may override. */
    public suspend fun awaitNativeFeedCapacity(): Unit = nativeFeeds?.awaitCapacity() ?: kotlinx.coroutines.awaitCancellation()
    public val state: StateFlow<MaxInitializationState>
    public val consent: StateFlow<MaxConsentState>

    public suspend fun initialize(configuration: MaxConfiguration, options: MaxStartupOptions = MaxStartupOptions()): MaxInitializationState
    public suspend fun showPrivacyOptions(): MaxConsentState

    public suspend fun openFullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy = MaxPreloadPolicy.forFormat(format),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxFullScreenControl

    public suspend fun openBanner(
        placement: MaxPlacement,
        configuration: MaxBannerConfiguration = MaxBannerConfiguration(),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxBannerControl

    public suspend fun openNativeFeed(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedSession? = null

    public suspend fun openNativeFeedControl(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
        sessionKey: String? = null,
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl? = nativeFeeds?.let {
        if (sessionKey == null) it.open(placement, policy, retention, onEvent = onEvent)
        else it.session(sessionKey, placement, policy, retention, onEvent = onEvent)
    } ?: if (sessionKey == null) openNativeFeed(placement, policy, retention, onEvent) else null
}

private val unchangedAdInventory = MutableStateFlow(0L).asStateFlow()
private val noAdEvents = MutableSharedFlow<MaxAdEvent>().asSharedFlow()

internal expect fun createManagedBannerHandle(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
): MaxBannerHandle<out Any>

/** An inert source for previews, ad-free screens and tests. */
public object MaxNoOpAds : MaxAdManager {
    override val state: StateFlow<MaxInitializationState> = MutableStateFlow(MaxInitializationState.Idle).asStateFlow()
    override val consent: StateFlow<MaxConsentState> = MutableStateFlow(MaxConsentState()).asStateFlow()
    override val canRequestAds: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
    override val events: SharedFlow<MaxAdEvent> = MutableSharedFlow<MaxAdEvent>().asSharedFlow()
    override val loadTelemetry: SharedFlow<MaxLoadTelemetry> = MutableSharedFlow<MaxLoadTelemetry>().asSharedFlow()

    override suspend fun initialize(configuration: MaxConfiguration, options: MaxStartupOptions): MaxInitializationState = state.value
    override suspend fun showPrivacyOptions(): MaxConsentState = consent.value

    override suspend fun openFullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxFullScreenControl = DisabledFullScreen

    override suspend fun openBanner(
        placement: MaxPlacement,
        configuration: MaxBannerConfiguration,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxBannerControl = DisabledBanner

    override suspend fun openNativeFeed(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        retention: MaxNativeRetentionPolicy,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession? = null
}

private val disabledAdError = MaxAdError(MaxAdErrorKind.Unsupported, "This host has disabled ads.")
private val disabledLoad = MaxLoadState.Failed(disabledAdError)
private val disabledState = MutableStateFlow<MaxLoadState>(disabledLoad).asStateFlow()

private object DisabledFullScreen : MaxFullScreenControl {
    override val state = disabledState
    override suspend fun load(): MaxLoadState = disabledLoad
    override suspend fun cancelPreload() = Unit
    override suspend fun show(): MaxShowResult = MaxShowResult.Unavailable(disabledAdError)
    override suspend fun close() = Unit
}

private object DisabledBanner : MaxBannerControl {
    override val state = disabledState
    override suspend fun load(timeout: Duration): MaxLoadState = disabledLoad
    override suspend fun refresh(timeout: Duration): MaxLoadState = disabledLoad
    override suspend fun enqueueRefresh() = Unit
    override suspend fun close() = Unit
}

private val activeFeedStatus = MutableStateFlow(MaxNativeFeedStatus.Active).asStateFlow()
