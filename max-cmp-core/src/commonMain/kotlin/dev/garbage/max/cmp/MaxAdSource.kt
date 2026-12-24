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
    /** A change invalidates previously loaded ads, even when permission stays enabled. */
    public val inventoryRevision: StateFlow<Long> get() = unchangedAdInventory
    /** Whether requests are currently admitted. Individual shows also require a presenter and a fresh ad. */
    public val canRequestAds: StateFlow<Boolean>
    /** Best-effort diagnostics across placements. Credit rewards through a direct callback. */
    public val events: SharedFlow<MaxAdEvent>
    /** Request attempts, including retries, and cache expiration events. */
    public val loadTelemetry: SharedFlow<MaxLoadTelemetry>
}

/** A reusable full-screen controller owned by the caller of [MaxAdManager.openFullScreen]. */
public interface MaxFullScreenControl {
    /** Current load and presentation state, ending in [MaxLoadState.Closed]. */
    public val state: StateFlow<MaxLoadState>
    /** Diagnostics for this controller. Implementations without an event source emit nothing. */
    public val events: SharedFlow<MaxAdEvent> get() = noAdEvents
    /** Checks cached inventory without starting a request. */
    public suspend fun availability(): MaxFullScreenAvailability =
        MaxFullScreenAvailability(if (state.value is MaxLoadState.Ready) 1 else 0, null)
    /** Preloads with placement defaults or reuses a matching fresh ad. */
    public suspend fun load(): MaxLoadState
    /** Loads with request-specific adapter parameters when the implementation supports them. */
    public suspend fun load(request: MaxFullScreenRequest): MaxLoadState = load()
    /** Associates the request with its trigger in load telemetry. */
    public suspend fun load(request: MaxFullScreenRequest, origin: MaxLoadOrigin): MaxLoadState = load(request)
    /** Drops queued, in-flight and cached inventory while leaving this controller reusable. */
    public suspend fun cancelPreload()
    /** Attempts to present a ready ad immediately, using placement defaults. */
    public suspend fun show(): MaxShowResult
    /**
     * Associates [onReward] with one presentation. MAX can deliver it after dismissal.
     * Avoid granting the same reward again from [MaxShowResult.Dismissed.reward].
     */
    public suspend fun show(options: MaxFullScreenShowOptions, onReward: (MaxReward) -> Unit = {}): MaxShowResult =
        show().also { (it as? MaxShowResult.Dismissed)?.reward?.let(onReward) }
    /** Ends ownership. An active native presentation can still deliver its callbacks. */
    public suspend fun close()
}

/** Manages the load and refresh lifecycle of one Banner placement. */
public interface MaxBannerControl {
    public val state: StateFlow<MaxLoadState>
    public val events: SharedFlow<MaxAdEvent> get() = noAdEvents
    /** Forwards visibility changes so the controller can pause automatic and queued UI refreshes. */
    public suspend fun setVisible(visible: Boolean): Unit = Unit
    /** Reuses a ready ad or waits up to [timeout] for a load. */
    public suspend fun load(timeout: Duration = 30.seconds): MaxLoadState
    /** Requests a replacement even offscreen. [timeout] bounds the caller's wait. */
    public suspend fun refresh(timeout: Duration = 30.seconds): MaxLoadState
    /** Accepts a refresh intent owned by the controller. Implementations should retain it across waiter cancellation. */
    public suspend fun enqueueRefresh()
    public suspend fun close()
}

/** Exclusive visibility and viewport binding for one UI owner of a shared Native feed. */
public interface MaxNativeFeedHost {
    /** False after another host takes over or this binding closes. */
    public val isCurrent: StateFlow<Boolean>
    public suspend fun updateWindow(window: MaxNativeFeedWindow)
    public suspend fun setActive(active: Boolean)
    /** Detaches this host without closing the shared session. */
    public suspend fun close()
}

/** Schedules Native inventory for stable slot IDs and hands out leases for rendering. */
public interface MaxNativeFeedControl {
    public val status: StateFlow<MaxNativeFeedStatus> get() = activeFeedStatus
    /** A keyed, shared implementation must provide exclusive, revocable host ownership. */
    public suspend fun attachHost(): MaxNativeFeedHost? = null
    public val state: StateFlow<Map<String, MaxNativeSlotState>>
    public suspend fun updateWindow(window: MaxNativeFeedWindow)
    public suspend fun setActive(active: Boolean)
    public suspend fun retryFailed()
    /** Requests a lease for a renderable creative. A missing or rejected creative returns null. */
    public suspend fun mount(slotId: String, canRender: (MaxNativeLease) -> Boolean = { true }): MaxNativeLease?
    /** Returns the exact lease issued for [slotId] on disposal, even if a view never attached. */
    public suspend fun release(slotId: String, lease: MaxNativeLease)
    /** Ends the entire session. For a shared feed, detach the host binding when leaving one screen. */
    public suspend fun close()
}

/** Optional operations. Null on a manager means the backend does not expose this capability. */
public interface MaxConsentControls {
    /** Last UMP snapshot, including operation errors. */
    public val consent: StateFlow<MaxConsentState>
    /** Whether to expose a privacy options entry point for the configured consent provider. */
    public val privacyOptionsAvailable: StateFlow<Boolean>
    /**
     * Refreshes UMP information. Set [present] to show the required form with a foreground
     * host. When MAX manages consent, use [showPrivacyOptions] for subsequent choices.
     */
    public suspend fun refreshConsent(configuration: MaxConsentConfiguration = MaxConsentConfiguration(), present: Boolean = false): MaxConsentState
    /** Opens the privacy choices UI. Inspect the returned state for a presentation error. */
    public suspend fun showPrivacyOptions(): MaxConsentState
    /** Development-only reset of stored UMP choices. Does not restart MAX. */
    public suspend fun resetConsentForTesting()
    /** Writes the supplied MAX flags. Refresh UMP separately if consent information changed. */
    public suspend fun updatePrivacy(privacy: MaxPrivacy)
    /** Reads iOS tracking authorization without displaying a prompt. */
    public suspend fun trackingAuthorization(): MaxTrackingAuthorization
    /** Requests iOS tracking permission if available. A busy or unavailable presenter can leave the status unchanged. */
    public suspend fun requestTrackingAuthorization(): MaxTrackingAuthorization
}

/** Process-wide publisher and request settings. Individual ad requests cannot override the publisher ID. */
public interface MaxPublisherControls {
    /** Current publisher identifier and configured segments. */
    public val publisherInfo: StateFlow<MaxPublisherInfo>
    /** Replaces the optional publisher user identifier. Pass null to clear it. */
    public suspend fun updatePublisherId(userIdentifier: String?)
    /** Applies a batch after startup and reports whether the host must replace cached ads. */
    public suspend fun updateRequestSettings(settings: MaxRequestSettings): MaxRequestSettingsResult
    /** Sets the default MAX mute preference. A presentation override takes priority until it ends. */
    public suspend fun setMuted(muted: Boolean)
}

/** Inspect native MAX integration, adapter startup and request timing. */
public interface MaxSdkDiagnostics {
    /** Adapter startup snapshots, which can update after the initial wait ends. */
    public val adapterStartup: StateFlow<MaxAdapterStartup>
    /** Native request notifications for Banner and full-screen formats. */
    public val requests: SharedFlow<MaxAdRequest>
    /** Per-attempt timing summaries. Use [MaxAdSource.loadTelemetry] for richer diagnostics. */
    public val loadMeasurements: SharedFlow<MaxLoadMeasurement>
    /** Returns the native AppLovin SDK version on the current platform. */
    public suspend fun sdkVersion(): String
    /** Reads the networks and adapter versions currently reported by MAX. */
    public suspend fun mediatedNetworks(): List<MaxMediatedNetwork>
    /** Requests the MAX Mediation Debugger. Returns false if either the SDK or presenter is unavailable. */
    public suspend fun showMediationDebugger(): Boolean
    /** Requests the MAX Creative Debugger. Returns false if either the SDK or presenter is unavailable. */
    public suspend fun showCreativeDebugger(): Boolean
}

/**
 * Injectable entry point for host code. [MaxAds] supplies the native implementation and
 * [MaxNoOpAds] keeps ad-free screens inert. Optional control groups return null when unavailable.
 */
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

    /** Initializes the configured backend and returns its current startup result. */
    public suspend fun initialize(configuration: MaxConfiguration, options: MaxStartupOptions = MaxStartupOptions()): MaxInitializationState
    /** Presents the configured provider's privacy options when available. */
    public suspend fun showPrivacyOptions(): MaxConsentState

    /** Opens a controller without loading. Close the controller when its owner ends. */
    public suspend fun openFullScreen(
        format: MaxFormat,
        placement: MaxPlacement,
        policy: MaxPreloadPolicy = MaxPreloadPolicy.forFormat(format),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxFullScreenControl

    /** Creates a Banner controller. Forward visibility changes and close it on disposal. */
    public suspend fun openBanner(
        placement: MaxPlacement,
        configuration: MaxBannerConfiguration = MaxBannerConfiguration(),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxBannerControl

    /** Opens an independently owned Native feed, or returns null if unsupported. */
    public suspend fun openNativeFeed(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
        onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedSession? = null

    /**
     * Opens a dedicated feed when [sessionKey] is null or acquires a shared session by key.
     * Attach a [MaxNativeFeedHost] for shared visibility control. Returns null if unavailable.
     */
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
