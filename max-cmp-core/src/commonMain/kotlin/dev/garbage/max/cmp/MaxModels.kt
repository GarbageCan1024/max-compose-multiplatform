package dev.garbage.max.cmp

import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.hours

/** Ad formats exposed to the host. [RewardedInterstitial] uses a Rewarded unit after a host-provided introduction. */
public enum class MaxFormat { Banner, Interstitial, Rewarded, RewardedInterstitial, Native, AppOpen }

/**
 * MAX ad unit IDs for the platforms the app uses. Omitted IDs remain empty.
 * Only the current platform is validated, before opening/requesting an ad or selective startup.
 */
public data class MaxAdUnitIds(public val android: String = "", public val ios: String = "") {
    internal fun requireAndroid(): String = android.trim().ifBlank { throw MissingMaxAdUnitId("Android", "android") }
    internal fun requireIos(): String = ios.trim().ifBlank { throw MissingMaxAdUnitId("iOS", "ios") }
}

internal class MissingMaxAdUnitId(platform: String, parameter: String) : IllegalArgumentException(
    "A MAX ad unit ID for $platform is required. Set MaxAdUnitIds($parameter = ...) before using this placement on $platform.",
) {
    fun toAdError(): MaxAdError = MaxAdError(MaxAdErrorKind.Configuration, checkNotNull(message))
}

/** Values passed as native in-process MAX adapter parameters for a placement. */
public sealed interface MaxLocalExtra {
    public data class Text(public val value: String) : MaxLocalExtra
    public data class TextList(public val values: List<String>) : MaxLocalExtra
    public data class WholeNumber(public val value: Long) : MaxLocalExtra
    public data class Decimal(public val value: Double) : MaxLocalExtra {
        init { require(value.isFinite()) }
    }
    public data class Flag(public val value: Boolean) : MaxLocalExtra
}

/**
 * One ad opportunity in the host app.
 *
 * @property id Stable, nonblank host key used to correlate callbacks and diagnostics.
 * @property adUnitIds MAX dashboard IDs for the same ad format on each supported platform.
 * @property placement Optional MAX reporting label, independent of [id].
 * @property customData Optional MAX custom data, limited to 8 KiB in UTF-8.
 * @property networkExtras String parameters understood by the selected adapter.
 * @property localExtras Typed parameters supplied to the adapter on the device.
 */
public data class MaxPlacement(
    public val id: String,
    public val adUnitIds: MaxAdUnitIds,
    public val placement: String? = null,
    public val customData: String? = null,
    public val networkExtras: Map<String, String> = emptyMap(),
    public val localExtras: Map<String, MaxLocalExtra> = emptyMap(),
) {
    init {
        require(id.isNotBlank()) { "A placement ID is required." }
        require(customData == null || customData.encodeToByteArray().size <= 8192) {
            "MAX custom data is limited to 8 KiB."
        }
    }
}

/** Explicit MAX privacy flags. A null flag leaves its current native value unchanged. */
public data class MaxPrivacy(public val hasUserConsent: Boolean? = null, public val doNotSell: Boolean? = null)

/**
 * Publisher settings shared by the process. [userIdentifier] is optional and can be changed
 * through [MaxPublisherControls.updatePublisherId]. [segments] are supplied at SDK startup.
 */
public data class MaxPublisherInfo(
    public val userIdentifier: String? = null,
    public val segments: Map<Int, List<Int>> = emptyMap(),
)

/**
 * Selects who handles consent before MAX starts.
 *
 * - [GatherBeforeInitialize] refreshes UMP information and presents a required form.
 * - [InitializeIfAlreadyAllowed] checks UMP permission without presenting a form.
 * - [AppManaged] delegates the decision to the host or [MaxStartupOptions.managedConsent].
 */
public enum class MaxConsentMode { GatherBeforeInitialize, InitializeIfAlreadyAllowed, AppManaged }

/** UMP's reported consent status. Use [MaxAds.canRequestAds] for the current request decision. */
public enum class MaxConsentStatus { Unknown, Required, NotRequired, Obtained }

/** UMP's requirement for an in-app privacy options entry point. */
public enum class MaxPrivacyOptionsStatus { Unknown, Required, NotRequired }

/** iOS App Tracking Transparency status. Android reports [Unavailable]. */
public enum class MaxTrackingAuthorization { Unavailable, NotDetermined, Restricted, Denied, Authorized }

/** Region override for UMP test devices. Keep [Default] in production. */
public enum class MaxConsentDebugGeography { Default, Eea, NotEea, RegulatedUsState }

/**
 * Google UMP configuration. Register UMP's hashed test IDs in [testDeviceHashedIds] and
 * use [debugGeography] only for testing. MAX test device IDs are configured separately.
 *
 * [expectedGoogleAppId] optionally checks the Google application ID already configured
 * in the host manifest or Info.plist.
 */
public data class MaxConsentConfiguration(
    public val mode: MaxConsentMode = MaxConsentMode.GatherBeforeInitialize,
    public val debugGeography: MaxConsentDebugGeography = MaxConsentDebugGeography.Default,
    public val testDeviceHashedIds: List<String> = emptyList(),
    public val tagForUnderAgeOfConsent: Boolean = false,
    public val expectedGoogleAppId: String? = null,
) {
    init { require(expectedGoogleAppId == null || expectedGoogleAppId.isNotBlank()) }
}

/**
 * Latest UMP information, including any [error] from the operation. [canRequestAds] here
 * describes UMP permission only. [MaxAds.canRequestAds] also accounts for MAX startup and
 * other request restrictions.
 */
public data class MaxConsentState(
    public val status: MaxConsentStatus = MaxConsentStatus.Unknown,
    public val privacyOptions: MaxPrivacyOptionsStatus = MaxPrivacyOptionsStatus.Unknown,
    public val canRequestAds: Boolean = false,
    public val error: MaxAdError? = null,
)

/**
 * Process-wide configuration passed to [MaxAds.initialize]. The default [consent] flow
 * gathers Google UMP consent before starting MAX. Supply the same configuration on retries.
 *
 * @property sdkKey AppLovin SDK key from the MAX account.
 * @property testDeviceAdvertisingIds Android advertising IDs or iOS IDFAs for MAX test devices.
 * @property verboseLogging Enables native MAX verbose output independently of [MaxLogger].
 * @property muted Default MAX audio setting, adjustable through [MaxPublisherControls.setMuted].
 * @property adapterStartupWait Maximum wait for adapters that report they are initializing,
 *   between zero and 30 seconds. Zero skips waiting. Inspect [MaxAds.adapterStartup] for details.
 */
public data class MaxConfiguration(
    public val sdkKey: String,
    public val privacy: MaxPrivacy = MaxPrivacy(),
    public val publisher: MaxPublisherInfo = MaxPublisherInfo(),
    public val consent: MaxConsentConfiguration = MaxConsentConfiguration(),
    public val testDeviceAdvertisingIds: List<String> = emptyList(),
    public val verboseLogging: Boolean = false,
    public val muted: Boolean = false,
    public val adapterStartupWait: Duration = 5.seconds,
) {
    init {
        require(sdkKey.isNotBlank()) { "A MAX SDK key is required." }
        require(adapterStartupWait in Duration.ZERO..30.seconds)
    }
}

/**
 * Native MAX terms, privacy and UMP flow. Use with [MaxConsentMode.AppManaged] and a
 * foreground presenter. Supply HTTPS policy and terms URLs. Reserve [forceGdprForTesting]
 * for development builds.
 */
public data class MaxManagedConsent(
    public val privacyPolicyUrl: String,
    public val termsOfServiceUrl: String? = null,
    public val showTermsInGdpr: Boolean = false,
    public val forceGdprForTesting: Boolean = false,
) {
    init {
        require(privacyPolicyUrl.startsWith("https://") && privacyPolicyUrl.length > 8)
        require(termsOfServiceUrl == null || termsOfServiceUrl.startsWith("https://") && termsOfServiceUrl.length > 8)
    }
}

/**
 * Optional controls for [MaxAds.initialize].
 *
 * @property adUnits Ad units for selective MAX initialization. Empty uses normal startup.
 * @property startFromStoredConsent Allows cached UMP permission after the current refresh
 *   starts when tracking authorization is no longer pending. Refreshed permission still applies.
 * @property managedConsent Delegates consent to MAX. Incompatible with [startFromStoredConsent].
 * @property requireTestMode Blocks ad requests unless MAX reports test mode. Configure test
 *   devices separately through [MaxConfiguration.testDeviceAdvertisingIds].
 * @property initializationHooks Synchronous callbacks run first at each applicable phase.
 * @property suspendingInitializationHooks Awaited in order after the synchronous callbacks.
 */
public data class MaxStartupOptions(
    public val adUnits: List<MaxAdUnitIds> = emptyList(),
    public val startFromStoredConsent: Boolean = false,
    public val managedConsent: MaxManagedConsent? = null,
    public val requireTestMode: Boolean = false,
    public val initializationHooks: List<MaxInitializationHook> = emptyList(),
    public val suspendingInitializationHooks: List<MaxSuspendingInitializationHook> = emptyList(),
) {
    init {
        require(managedConsent == null || !startFromStoredConsent) { "Choose one consent startup flow." }
    }
}

/** Startup checkpoints. [BeforeConsent] applies only to wrapper-managed UMP flows. */
public enum class MaxInitializationPhase { BeforeConsent, BeforeSdk, AfterSdk }

/** Observes startup on the main dispatcher. Keep callbacks short. */
public fun interface MaxInitializationHook {
    public fun onPhase(phase: MaxInitializationPhase)
}

/** Runs before startup advances to the next phase. Hook failures are logged and startup continues. */
public fun interface MaxSuspendingInitializationHook {
    public suspend fun onPhase(phase: MaxInitializationPhase, configuration: MaxConfiguration)
}

/** A native MAX request notification for a Banner or full-screen ad. */
public data class MaxAdRequest(
    public val placementId: String,
    public val format: MaxFormat,
    public val adUnitId: String,
)

/** State of MAX startup. Even after [Ready], check [MaxAds.canRequestAds] before requesting ads. */
public sealed interface MaxInitializationState {
    public data object Idle : MaxInitializationState
    public data object GatheringConsent : MaxInitializationState
    public data object Initializing : MaxInitializationState
    public data class Ready(public val countryCode: String?, public val testModeEnabled: Boolean) : MaxInitializationState
    public data class Failed(public val error: MaxAdError) : MaxInitializationState
}

/** Stable error categories for host handling across platforms. */
public enum class MaxAdErrorKind { NotInitialized, NotReady, NoHost, Busy, Closed, Consent, Unsupported, Load, Display, Timeout, Configuration }

/** Common failure with optional native MAX code, mediated network diagnostics and waterfall details. */
public data class MaxAdError(
    public val kind: MaxAdErrorKind,
    public val message: String,
    public val platformCode: Long? = null,
    public val mediatedNetworkCode: Long? = null,
    public val mediatedNetworkMessage: String? = null,
    public val waterfall: MaxWaterfall? = null,
)

/** Adapter state as reported by MAX. [Unreported] covers missing or unknown native status codes. */
public enum class MaxAdapterStatus {
    NotInitialized, DoesNotApply, Initializing, InitializedUnknown, Failed, Initialized, Unreported,
}

/**
 * Adapter observation during MAX initialization. A [Finished] snapshot can still change
 * as late adapters finish. Its timeout flag describes the initial wait only.
 */
public sealed interface MaxAdapterStartup {
    public data object Idle : MaxAdapterStartup
    public data class Waiting(public val networks: List<MaxMediatedNetwork>) : MaxAdapterStartup
    public data class Finished(
        public val networks: List<MaxMediatedNetwork>,
        public val timedOut: Boolean,
    ) : MaxAdapterStartup
}

internal fun maxAdapterStatus(code: Int?): MaxAdapterStatus = when (code) {
    -4 -> MaxAdapterStatus.NotInitialized
    -3 -> MaxAdapterStatus.DoesNotApply
    -2 -> MaxAdapterStatus.Initializing
    -1 -> MaxAdapterStatus.InitializedUnknown
    0 -> MaxAdapterStatus.Failed
    1 -> MaxAdapterStatus.Initialized
    else -> MaxAdapterStatus.Unreported
}

/** One network's participation in a MAX waterfall. */
public enum class MaxNetworkLoadState { NotAttempted, Loaded, Failed, Unknown }

/** Network and adapter versions and status, where exposed by the native MAX SDK. */
public data class MaxMediatedNetwork(
    public val name: String?,
    public val adapterClassName: String?,
    public val adapterVersion: String?,
    public val sdkVersion: String?,
    public val initializationStatus: MaxAdapterStatus,
)

/** The outcome, latency and optional failure details for one network in [MaxWaterfall]. */
public data class MaxNetworkResponse(
    public val state: MaxNetworkLoadState,
    public val network: MaxMediatedNetwork?,
    public val latencyMillis: Long,
    public val bidding: Boolean,
    public val errorCode: Long?,
    public val errorMessage: String?,
)

/** MAX waterfall diagnostics for a single request, including per-network responses. */
public data class MaxWaterfall(
    public val name: String?,
    public val testName: String?,
    public val latencyMillis: Long,
    public val responses: List<MaxNetworkResponse>,
)

/**
 * Creative metadata reported by MAX. Use [instanceId] when present to match callbacks
 * for the same creative, including when multiple ads share a placement.
 */
public data class MaxAdInfo(
    public val adUnitId: String,
    public val networkName: String?,
    public val networkPlacement: String?,
    public val placement: String?,
    public val creativeId: String?,
    public val waterfall: MaxWaterfall?,
    public val requestLatencyMillis: Long? = null,
    public val dspName: String? = null,
    public val dspId: String? = null,
    public val adReviewCreativeId: String? = null,
    public val width: Int? = null,
    public val height: Int? = null,
    /** Process-local creative identity for correlating load, presentation and late revenue callbacks. */
    public val instanceId: Long? = null,
)

/** How MAX determined the reported impression revenue. */
public enum class MaxRevenuePrecision { Exact, Estimated, PublisherProvided, Undefined }

/**
 * Impression revenue in USD. [valueMicros] is the rounded amount in millionths of a dollar.
 * [amountUsd] is the original amount from MAX. Both values represent the same revenue event.
 */
public data class MaxAdValue(
    public val valueMicros: Long,
    public val precision: MaxRevenuePrecision,
    public val currencyCode: String = "USD",
    /** Original SDK amount, before rounding to whole micro-units. */
    public val amountUsd: Double = valueMicros / 1_000_000.0,
)

/** The amount and label MAX reports when the viewer earns a reward. */
public data class MaxReward(public val amount: Long, public val label: String)

/**
 * Ad callbacks keyed by [MaxPlacement.id]. [Paid] and [RewardEarned] can arrive after
 * [Dismissed]. Use the presentation's reward callback to credit a reward once.
 */
public sealed interface MaxAdEvent {
    public val placementId: String
    public data class Loaded(override val placementId: String, public val ad: MaxAdInfo) : MaxAdEvent
    public data class LoadFailed(override val placementId: String, public val error: MaxAdError) : MaxAdEvent
    public data class Displayed(override val placementId: String, public val ad: MaxAdInfo) : MaxAdEvent
    public data class DisplayFailed(override val placementId: String, public val error: MaxAdError) : MaxAdEvent
    public data class Clicked(override val placementId: String, public val ad: MaxAdInfo) : MaxAdEvent
    public data class Expanded(override val placementId: String, public val ad: MaxAdInfo) : MaxAdEvent
    public data class Collapsed(override val placementId: String, public val ad: MaxAdInfo) : MaxAdEvent
    public data class Dismissed(override val placementId: String, public val ad: MaxAdInfo) : MaxAdEvent
    public data class Paid(override val placementId: String, public val ad: MaxAdInfo, public val value: MaxAdValue) : MaxAdEvent
    public data class RewardEarned(override val placementId: String, public val reward: MaxReward) : MaxAdEvent
    public data class Expired(override val placementId: String) : MaxAdEvent
}

internal fun MaxAdEvent.withInstanceId(id: Long): MaxAdEvent = when (this) {
    is MaxAdEvent.Loaded -> copy(ad = ad.copy(instanceId = id))
    is MaxAdEvent.Displayed -> copy(ad = ad.copy(instanceId = id))
    is MaxAdEvent.Clicked -> copy(ad = ad.copy(instanceId = id))
    is MaxAdEvent.Expanded -> copy(ad = ad.copy(instanceId = id))
    is MaxAdEvent.Collapsed -> copy(ad = ad.copy(instanceId = id))
    is MaxAdEvent.Dismissed -> copy(ad = ad.copy(instanceId = id))
    is MaxAdEvent.Paid -> copy(ad = ad.copy(instanceId = id))
    else -> this
}

/** Controller snapshot. A ready ad can expire or lose permission before presentation. */
public sealed interface MaxLoadState {
    public data object Idle : MaxLoadState
    public data object Loading : MaxLoadState
    public data class Ready(public val ad: MaxAdInfo) : MaxLoadState
    public data object Showing : MaxLoadState
    public data class Failed(public val error: MaxAdError) : MaxLoadState
    public data object Closed : MaxLoadState
}

/** Outcome of a full-screen presentation attempt. */
public sealed interface MaxShowResult {
    /** [reward] includes only a reward received by dismissal. A late reward reaches the callback separately. */
    public data class Dismissed(public val ad: MaxAdInfo, public val reward: MaxReward?) : MaxShowResult
    public data class Unavailable(public val error: MaxAdError) : MaxShowResult
}

/**
 * Full-screen preload limits and post-dismissal behavior. The default allows two total
 * attempts within one 30-second deadline. Use `attempts = 1` to disable retries.
 *
 * Set [reloadAfterDisplay] to refill on dismissal while the controller remains open and
 * ad requests are allowed. Call [MaxFullScreenAd.load] to start the first load.
 */
public data class MaxPreloadPolicy(
    /** Total attempts, including the initial request; only transient load failures are retried. */
    public val attempts: Int = 2,
    public val retryDelay: Duration = 2.seconds,
    /** Deadline for the whole load sequence, including retry delays. */
    public val loadTimeout: Duration = 30.seconds,
    /** Null selects the format default: four hours for App Open, one hour otherwise. */
    public val lifetime: Duration? = null,
    /** Preload after dismissal; display failures do not trigger another load. */
    public val reloadAfterDisplay: Boolean = false,
    /** Retain outstanding rewards after dismissal, independently of subsequent preloads. */
    public val rewardCallbackGrace: Duration = 30.seconds,
    /** A presentation retires when both callbacks arrive or the longer pending grace expires. */
    public val paidCallbackGrace: Duration = 30.seconds,
) {
    init {
        require(attempts >= 1)
        require(retryDelay.isFinite() && retryDelay.isPositive())
        require(loadTimeout.isFinite() && loadTimeout.isPositive())
        require(lifetime == null || lifetime.isFinite() && lifetime.isPositive())
        require(listOf(rewardCallbackGrace, paidCallbackGrace).all { it.isFinite() && !it.isNegative() })
    }

    public companion object {
        /** Wrapper cache defaults by format. MAX can expire a creative sooner. */
        public fun forFormat(format: MaxFormat): MaxPreloadPolicy = when (format) {
            MaxFormat.AppOpen -> MaxPreloadPolicy(lifetime = 4.hours)
            MaxFormat.Interstitial, MaxFormat.Rewarded, MaxFormat.RewardedInterstitial -> MaxPreloadPolicy(lifetime = 1.hours)
            else -> error("Only full-screen formats have a full-screen preload policy.")
        }
    }
}

/** Summary result for [MaxLoadMeasurement]. [MaxLoadResult] distinguishes more detailed outcomes. */
public enum class MaxLoadOutcome { Loaded, NoFillOrFailed, TimedOut }

/** Timing summary for a single attempt. Use [MaxAdSource.loadTelemetry] for origin, tags and errors. */
public data class MaxLoadMeasurement(
    public val placementId: String,
    public val format: MaxFormat,
    public val attempt: Int,
    public val elapsedMillis: Long,
    public val outcome: MaxLoadOutcome,
)

/** Whether a feature is native to MAX, assembled by the wrapper and host, or unavailable. */
public enum class MaxCapability { Native, Composed, Unsupported }

/** Cross-platform feature support for choosing an integration at runtime. */
public object MaxCapabilities {
    /** The host presents a dismissible introduction and then uses a MAX Rewarded ad unit. */
    public val rewardedInterstitial: MaxCapability = MaxCapability.Composed
    public val collapsibleBanner: MaxCapability = MaxCapability.Unsupported
    public val fluidBanner: MaxCapability = MaxCapability.Unsupported
    public val requestScopedPublisherId: MaxCapability = MaxCapability.Unsupported
    public val nativeVideoLifecycle: MaxCapability = MaxCapability.Unsupported
}

internal fun maxRevenue(usd: Double, precision: String?): MaxAdValue? {
    if (precision.isNullOrBlank() || !usd.isFinite() || usd < 0 || usd >= Long.MAX_VALUE.toDouble() / 1_000_000) return null
    val valuePrecision = when (precision.lowercase()) {
        "exact" -> MaxRevenuePrecision.Exact
        "estimated" -> MaxRevenuePrecision.Estimated
        "publisher_defined" -> MaxRevenuePrecision.PublisherProvided
        else -> MaxRevenuePrecision.Undefined
    }
    return MaxAdValue((usd * 1_000_000).roundToLong(), valuePrecision, amountUsd = usd)
}
