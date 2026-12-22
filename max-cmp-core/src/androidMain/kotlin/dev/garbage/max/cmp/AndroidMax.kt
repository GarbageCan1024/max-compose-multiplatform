package dev.garbage.max.cmp

import android.app.Activity
import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.applovin.mediation.MaxAd
import com.applovin.mediation.MaxAdWaterfallInfo
import com.applovin.mediation.MaxError
import com.applovin.mediation.MaxMediatedNetworkInfo
import com.applovin.mediation.MaxNetworkResponseInfo
import com.applovin.mediation.MaxRewardedAdListener
import com.applovin.mediation.MaxSegment
import com.applovin.mediation.MaxSegmentCollection
import com.applovin.mediation.ads.MaxAppOpenAd
import com.applovin.mediation.ads.MaxInterstitialAd
import com.applovin.mediation.ads.MaxRewardedAd
import com.applovin.sdk.AppLovinMediationProvider
import com.applovin.sdk.AppLovinPrivacySettings
import com.applovin.sdk.AppLovinSdk
import com.applovin.sdk.AppLovinSdkConfiguration.ConsentFlowUserGeography
import com.applovin.sdk.AppLovinSdkInitializationConfiguration
import com.google.android.ump.ConsentDebugSettings
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.FormError
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference
import com.applovin.mediation.MaxReward as NativeReward

/** Install from Application.onCreate so resumed Activities can be tracked without leaking them. */
public fun installMaxAndroid(application: Application): Unit = AndroidMax.install(application)

internal actual fun maxPlatform(): MaxPlatform = AndroidMax
internal fun maxBannerContext() = AndroidMax.bannerContext

private object AndroidMax : MaxPlatform, Application.ActivityLifecycleCallbacks {
    private val rewardedUnits = mutableMapOf<String, AndroidRewardedUnit>()
    private var application: Application? = null
    // Multiple activities can be resumed at once in split-screen and multi-display apps.
    private val resumedActivities = mutableListOf<WeakReference<Activity>>()
    override val foreground = MutableStateFlow(false)
    private val startedActivities = mutableSetOf<Activity>()
    private val lifecycleHandler = Handler(Looper.getMainLooper())
    private val reportBackground = Runnable {
        if (startedActivities.isEmpty()) foreground.value = false
    }
    private val app: Application get() = checkNotNull(application) { "Call installMaxAndroid from Application.onCreate." }
    private val sdk: AppLovinSdk get() = AppLovinSdk.getInstance(app)
    private val ump: ConsentInformation get() = UserMessagingPlatform.getConsentInformation(app)
    private val activity: Activity? get() = resumedActivities.asReversed().firstNotNullOfOrNull {
        it.get()?.takeUnless { host -> host.isFinishing || host.isDestroyed }
    }

    val bannerContext: android.content.Context get() = activity ?: app

    override val hasPresentationHost: Boolean get() = activity != null

    fun install(app: Application) {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Install MAX from the main thread." }
        check(application == null || application === app)
        if (application == null) {
            application = app
            installMaxLogBuildMode(app.applicationInfo)
            app.registerActivityLifecycleCallbacks(this)
            app.registerComponentCallbacks(AndroidMemoryCallbacks(::reportMemoryPressure))
        }
    }

    override fun onActivityResumed(activity: Activity) {
        removePresenter(activity)
        resumedActivities += WeakReference(activity)
        foreground.value = true
        reportMemoryPressure(MaxNativeMemoryPressure.Normal)
    }

    private fun removePresenter(activity: Activity) {
        resumedActivities.removeAll { reference -> reference.get().let { it == null || it === activity } }
    }

    override fun onActivityPaused(activity: Activity) = removePresenter(activity)

    override fun onActivityDestroyed(activity: Activity) {
        removePresenter(activity)
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) {
        startedActivities += activity
        lifecycleHandler.removeCallbacks(reportBackground)
    }
    override fun onActivityStopped(activity: Activity) {
        removePresenter(activity)
        startedActivities -= activity
        if (startedActivities.isEmpty()) lifecycleHandler.postDelayed(reportBackground, 700L)
    }
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    private var memoryWasTrimmed = false

    private fun reportMemoryPressure(value: MaxNativeMemoryPressure) {
        if (!memoryWasTrimmed && value == MaxNativeMemoryPressure.Normal) return
        memoryWasTrimmed = value != MaxNativeMemoryPressure.Normal
        MaxAds.nativeFeeds.reportSystemMemoryPressure(value)
    }

    override fun start(config: MaxConfiguration, options: MaxStartupOptions, onReady: (MaxInitializationState.Ready) -> Unit) {
        val adUnits = options.adUnits.map(::adUnitId).distinct()
        val builder = AppLovinSdkInitializationConfiguration.builder(config.sdkKey)
            .setMediationProvider(AppLovinMediationProvider.MAX)
            .setTestDeviceAdvertisingIds(config.testDeviceAdvertisingIds)
        if (adUnits.isNotEmpty()) builder.setAdUnitIds(adUnits)
        if (config.publisher.segments.isNotEmpty()) {
            val segments = MaxSegmentCollection.builder()
            config.publisher.segments.forEach { (key, values) -> segments.addSegment(MaxSegment(key, values)) }
            builder.segmentCollection = segments.build()
        }
        val configuration = builder.build()
        val nativeSettings = sdk.settings
        val settings = nativeSettings.termsAndPrivacyPolicyFlowSettings
        initializeWithManagedConsent(
            flow = options.managedConsent,
            url = Uri::parse,
            defaultGeography = ConsentFlowUserGeography.UNKNOWN,
            gdprGeography = ConsentFlowUserGeography.GDPR,
            read = {
                MaxManagedConsentSettings(
                    settings.isEnabled, settings.privacyPolicyUri, settings.termsOfServiceUri,
                    settings.shouldShowTermsAndPrivacyPolicyAlertInGdpr(), settings.debugUserGeography,
                )
            },
            write = { values ->
                settings.privacyPolicyUri = values.privacyPolicy
                settings.termsOfServiceUri = values.termsOfService
                settings.setShowTermsAndPrivacyPolicyAlertInGdpr(values.showTermsInGdpr)
                settings.debugUserGeography = values.geography
                settings.isEnabled = values.enabled
            },
        ) {
            initializeWithNativeSettings(
                config, nativeSettings.userIdentifier, nativeSettings.isMuted, nativeSettings.isVerboseLoggingEnabled,
                setPublisher = ::setPublisherId,
                setMuted = ::setMuted,
                setVerbose = nativeSettings::setVerboseLogging,
            ) {
                sdk.initialize(configuration) {
                    onReady(MaxInitializationState.Ready(it.countryCode, it.isTestModeEnabled))
                }
            }
        }
    }

    override val sdkVersion: String get() = AppLovinSdk.VERSION

    override fun showCreativeDebugger() = sdk.showCreativeDebugger()

    override fun managedPrivacyOptionsAvailable(): Boolean =
        sdk.configuration.consentFlowUserGeography == ConsentFlowUserGeography.GDPR && sdk.cmpService.hasSupportedCmp()

    override fun showManagedPrivacyOptions(completed: (MaxAdError?) -> Unit) {
        val host = activity ?: return completed(noConsentHost())
        sdk.cmpService.showCmpForExistingUser(host) { error ->
            completed(error?.let {
                MaxAdError(MaxAdErrorKind.Consent, it.message, it.code.value.toLong(), it.cmpCode.toLong(), it.cmpMessage)
            })
        }
    }

    override fun showMediationDebugger() = sdk.showMediationDebugger()

    override fun mediatedNetworks(): List<MaxMediatedNetwork> =
        sdk.availableMediatedNetworks.orEmpty().map { it.toCommon() }

    override fun setPublisherId(id: String?) {
        sdk.settings.userIdentifier = id
    }

    override fun privacySnapshot(): MaxPrivacy = MaxPrivacy(
        hasUserConsent = if (AppLovinPrivacySettings.isUserConsentSet()) AppLovinPrivacySettings.hasUserConsent() else null,
        doNotSell = if (AppLovinPrivacySettings.isDoNotSellSet()) AppLovinPrivacySettings.isDoNotSell() else null,
    )

    override fun setPrivacy(privacy: MaxPrivacy) {
        privacy.hasUserConsent?.let { AppLovinPrivacySettings.setHasUserConsent(it) }
        privacy.doNotSell?.let { AppLovinPrivacySettings.setDoNotSell(it) }
    }

    override fun setMuted(muted: Boolean) {
        sdk.settings.isMuted = muted
    }

    override fun consentState(): MaxConsentState = MaxConsentState(
        status = when (ump.consentStatus) {
            ConsentInformation.ConsentStatus.REQUIRED -> MaxConsentStatus.Required
            ConsentInformation.ConsentStatus.NOT_REQUIRED -> MaxConsentStatus.NotRequired
            ConsentInformation.ConsentStatus.OBTAINED -> MaxConsentStatus.Obtained
            else -> MaxConsentStatus.Unknown
        },
        privacyOptions = when (ump.privacyOptionsRequirementStatus) {
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED -> MaxPrivacyOptionsStatus.Required
            ConsentInformation.PrivacyOptionsRequirementStatus.NOT_REQUIRED -> MaxPrivacyOptionsStatus.NotRequired
            else -> MaxPrivacyOptionsStatus.Unknown
        },
        canRequestAds = ump.canRequestAds(),
    )

    override fun validateConsentConfiguration(config: MaxConsentConfiguration): MaxAdError? {
        val expectedAppId = config.expectedGoogleAppId ?: return null
        val metadata = app.packageManager.getApplicationInfo(app.packageName, android.content.pm.PackageManager.GET_META_DATA).metaData
        return if (metadata?.getString("com.google.android.gms.ads.APPLICATION_ID") == expectedAppId) null
        else MaxAdError(MaxAdErrorKind.Configuration, "The Google UMP app ID does not match the Android manifest.")
    }

    override fun updateConsent(config: MaxConsentConfiguration, completed: (MaxAdError?) -> Unit) {
        val host = activity ?: return completed(noConsentHost())
        val parameters = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(config.tagForUnderAgeOfConsent)
        if (config.debugGeography != MaxConsentDebugGeography.Default || config.testDeviceHashedIds.isNotEmpty()) {
            val debug = ConsentDebugSettings.Builder(app)
            when (config.debugGeography) {
                MaxConsentDebugGeography.Eea -> debug.setDebugGeography(ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_EEA)
                MaxConsentDebugGeography.NotEea -> debug.setDebugGeography(ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_OTHER)
                MaxConsentDebugGeography.RegulatedUsState -> debug.setDebugGeography(ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_REGULATED_US_STATE)
                MaxConsentDebugGeography.Default -> Unit
            }
            config.testDeviceHashedIds.forEach { debug.addTestDeviceHashedId(it) }
            parameters.setConsentDebugSettings(debug.build())
        }
        ump.requestConsentInfoUpdate(host, parameters.build(), { completed(null) }, { completed(it.toCommon()) })
    }

    override fun presentConsentForm(completed: (MaxAdError?) -> Unit) {
        val host = activity ?: return completed(noConsentHost())
        UserMessagingPlatform.loadAndShowConsentFormIfRequired(host) { completed(it?.toCommon()) }
    }

    override fun showPrivacyOptions(completed: (MaxAdError?) -> Unit) {
        val host = activity ?: return completed(noConsentHost())
        UserMessagingPlatform.showPrivacyOptionsForm(host) { completed(it?.toCommon()) }
    }

    override fun resetConsent() = ump.reset()
    override fun trackingAuthorization(): MaxTrackingAuthorization = MaxTrackingAuthorization.Unavailable
    override fun requestTrackingAuthorization(completed: (MaxTrackingAuthorization) -> Unit) =
        completed(trackingAuthorization())

    override fun adUnitId(ids: MaxAdUnitIds): String = ids.requireAndroid()

    override fun fullscreen(
        format: MaxFormat,
        unitId: String,
        placement: MaxPlacement,
        onEvent: (MaxAdEvent) -> Unit,
        onRequest: (String) -> Unit,
        onReloadExpired: (MaxAdInfo) -> Unit,
    ): MaxFullScreenDriver {
        val adapter = AndroidFullScreenListener(placement.id, event = onEvent)
        val sdkPlacement = placement.placement
        val customData = placement.customData
        return when (format) {
            MaxFormat.Interstitial -> {
                val ad = MaxInterstitialAd(unitId)
                ad.setListener(adapter)
                ad.setRevenueListener(adapter::onRevenue)
                ad.setRequestListener(onRequest)
                ad.setAdReviewListener(androidAdReviewIds)
                ad.setExpirationListener { _, new -> onReloadExpired(new.toCommon()) }
                placement.networkExtras.forEach(ad::setExtraParameter)
                placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameter(key, value.toAndroidValue()) }
                AndroidFullScreenDriver({ ad.isReady }, { ad.isShowing }, ad::loadAd, { host, options ->
                    ad.showAd(options.placement ?: sdkPlacement, options.customData ?: customData, host)
                }, {
                    ad.setAdReviewListener(null)
                    ad.destroy()
                }, ::activity)
            }
            MaxFormat.Rewarded -> rewardedUnits.getOrPut(unitId) { AndroidRewardedUnit(unitId) { rewardedUnits.remove(unitId) } }
                .open(placement, onEvent, onRequest, onReloadExpired, ::activity)
            MaxFormat.AppOpen -> {
                val ad = MaxAppOpenAd(unitId)
                ad.setListener(adapter)
                ad.setRevenueListener(adapter::onRevenue)
                ad.setRequestListener(onRequest)
                ad.setAdReviewListener(androidAdReviewIds)
                ad.setExpirationListener { _, new -> onReloadExpired(new.toCommon()) }
                placement.networkExtras.forEach(ad::setExtraParameter)
                placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameter(key, value.toAndroidValue()) }
                AndroidFullScreenDriver({ ad.isReady }, { ad.isShowing }, ad::loadAd, { _, options ->
                    ad.showAd(options.placement ?: sdkPlacement, options.customData ?: customData)
                }, {
                    ad.setAdReviewListener(null)
                    ad.destroy()
                }, ::activity)
            }
            else -> error("Unsupported native full-screen format: $format")
        }
    }
}

private class AndroidFullScreenDriver(
    private val ready: () -> Boolean,
    private val showing: () -> Boolean,
    private val request: () -> Unit,
    private val display: (Activity, MaxFullScreenShowOptions) -> Unit,
    private val destroy: () -> Unit,
    private val host: () -> Activity?,
) : MaxFullScreenDriver {
    override val isReady: Boolean get() = ready()
    override val isShowing: Boolean get() = showing()
    override suspend fun load() = request()
    override fun show(): Boolean = show(MaxFullScreenShowOptions())
    override fun show(options: MaxFullScreenShowOptions): Boolean {
        val activity = host() ?: return false
        display(activity, options)
        return true
    }
    override fun close() = destroy()
}

internal open class AndroidFullScreenListener(
    private val placementId: String,
    private val bannerIds: MaxBannerCreativeIds<MaxAd>? = null,
    private val event: (MaxAdEvent) -> Unit,
) : MaxRewardedAdListener {
    protected fun report(ad: MaxAd, value: MaxAdEvent) {
        if (bannerIds == null) event(value)
        else onAndroidMain { event(value.withInstanceId(bannerIds[ad])) }
    }

    override fun onAdLoaded(ad: MaxAd) = report(ad, MaxAdEvent.Loaded(placementId, ad.toCommon()))

    override fun onAdLoadFailed(adUnitId: String, error: MaxError) =
        event(MaxAdEvent.LoadFailed(placementId, error.toCommon(MaxAdErrorKind.Load)))

    override fun onAdDisplayFailed(ad: MaxAd, error: MaxError) =
        event(MaxAdEvent.DisplayFailed(placementId, error.toCommon(MaxAdErrorKind.Display)))

    override fun onAdDisplayed(ad: MaxAd) = report(ad, MaxAdEvent.Displayed(placementId, ad.toCommon()))
    override fun onAdHidden(ad: MaxAd) = report(ad, MaxAdEvent.Dismissed(placementId, ad.toCommon()))
    override fun onAdClicked(ad: MaxAd) = report(ad, MaxAdEvent.Clicked(placementId, ad.toCommon()))

    override fun onUserRewarded(ad: MaxAd, reward: NativeReward) =
        event(MaxAdEvent.RewardEarned(placementId, MaxReward(reward.amount.toLong(), reward.label)))

    fun onRevenue(ad: MaxAd) {
        val value = maxRevenue(ad.revenue, ad.revenuePrecision) ?: return
        report(ad, MaxAdEvent.Paid(placementId, ad.toCommon(), value))
    }
}

private fun noConsentHost() = MaxAdError(MaxAdErrorKind.NoHost, "A foreground Activity is required for UMP.")
private fun FormError.toCommon() = MaxAdError(MaxAdErrorKind.Consent, message, errorCode.toLong())

internal fun MaxError.toCommon(kind: MaxAdErrorKind): MaxAdError =
    MaxAdError(kind, message, code.toLong(), mediatedNetworkErrorCode.toLong(), mediatedNetworkErrorMessage, waterfall?.toCommon())

internal fun MaxAd.toCommon(): MaxAdInfo = MaxAdInfo(
    adUnitId, networkName, networkPlacement, placement, creativeId, waterfall?.toCommon(),
    requestLatencyMillis, dspName, dspId, androidAdReviewIds[this], size.width, size.height,
)

private fun MaxMediatedNetworkInfo.toCommon(): MaxMediatedNetwork =
    MaxMediatedNetwork(name, adapterClassName, adapterVersion, sdkVersion, maxAdapterStatus(initializationStatus?.code))

private fun MaxAdWaterfallInfo.toCommon(): MaxWaterfall = MaxWaterfall(
    name, testName, latencyMillis, networkResponses.orEmpty().map {
        MaxNetworkResponse(
            when (it.adLoadState) {
                MaxNetworkResponseInfo.AdLoadState.AD_LOAD_NOT_ATTEMPTED -> MaxNetworkLoadState.NotAttempted
                MaxNetworkResponseInfo.AdLoadState.AD_LOADED -> MaxNetworkLoadState.Loaded
                MaxNetworkResponseInfo.AdLoadState.FAILED_TO_LOAD -> MaxNetworkLoadState.Failed
                else -> MaxNetworkLoadState.Unknown
            },
            it.mediatedNetwork?.toCommon(), it.latencyMillis, it.isBidding,
            it.error?.code?.toLong(), it.error?.message,
        )
    },
)

internal fun MaxLocalExtra.toAndroidValue(): Any = when (this) {
    is MaxLocalExtra.Text -> value
    is MaxLocalExtra.TextList -> values.toList()
    is MaxLocalExtra.WholeNumber -> value
    is MaxLocalExtra.Decimal -> value
    is MaxLocalExtra.Flag -> value
}

private class AndroidRewardedUnit(unit: String, onEmpty: () -> Unit) {
    private val ad = MaxRewardedAd.getInstance(unit)
    private var extras = emptySet<String>()
    private var localExtras = emptySet<String>()
    private val routes = MaxRewardedRoutes<MaxAd> {
        onEmpty()
        ad.setListener(null)
        ad.setRevenueListener(null)
        ad.setRequestListener(null)
        ad.setAdReviewListener(null)
        ad.setExpirationListener(null)
        ad.destroy()
    }
    private val listener = object : MaxRewardedAdListener {
        override fun onAdLoaded(ad: MaxAd) = onAndroidMain { routes.loaded(ad, ad.toCommon()) }
        override fun onAdLoadFailed(adUnitId: String, error: MaxError) = onAndroidMain { routes.failed(error.toCommon(MaxAdErrorKind.Load)) }
        override fun onAdDisplayFailed(ad: MaxAd, error: MaxError) = onAndroidMain { routes.event(ad) { MaxAdEvent.DisplayFailed(it, error.toCommon(MaxAdErrorKind.Display)) } }
        override fun onAdDisplayed(ad: MaxAd) = onAndroidMain { routes.event(ad) { MaxAdEvent.Displayed(it, ad.toCommon()) } }
        override fun onAdHidden(ad: MaxAd) = onAndroidMain { routes.event(ad) { MaxAdEvent.Dismissed(it, ad.toCommon()) } }
        override fun onAdClicked(ad: MaxAd) = onAndroidMain { routes.event(ad) { MaxAdEvent.Clicked(it, ad.toCommon()) } }
        override fun onUserRewarded(ad: MaxAd, reward: NativeReward) = onAndroidMain { routes.event(ad) { MaxAdEvent.RewardEarned(it, MaxReward(reward.amount.toLong(), reward.label)) } }
    }
    init {
        ad.setListener(listener)
        ad.setAdReviewListener(androidAdReviewIds)
        ad.setRevenueListener { native -> onAndroidMain {
            maxRevenue(native.revenue, native.revenuePrecision)?.let { value ->
                routes.event(native) { MaxAdEvent.Paid(it, native.toCommon(), value) }
            }
        } }
        ad.setRequestListener { id -> onAndroidMain { routes.requested(id) } }
        ad.setExpirationListener { previous, replacement -> onAndroidMain { routes.expired(previous, replacement, replacement.toCommon()) } }
    }
    fun open(placement: MaxPlacement, event: (MaxAdEvent) -> Unit, request: (String) -> Unit,
        expired: (MaxAdInfo) -> Unit, host: () -> Activity?): MaxFullScreenDriver {
        val owner = routes.open(placement, event, request, expired)
        return AndroidFullScreenDriver({ owner.isReady && ad.isReady }, { ad.isShowing }, {
            owner.begin()
            try {
                (extras - placement.networkExtras.keys).forEach { ad.setExtraParameter(it, null) }
                (localExtras - placement.localExtras.keys).forEach { ad.setLocalExtraParameter(it, null) }
                extras = placement.networkExtras.keys.toSet()
                localExtras = placement.localExtras.keys.toSet()
                placement.networkExtras.forEach(ad::setExtraParameter)
                placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameter(key, value.toAndroidValue()) }
                ad.loadAd()
            } catch (_: Exception) {
                routes.failed(MaxAdError(MaxAdErrorKind.Load, "MAX could not start the rewarded request."))
            }
        }, { activity, options ->
            check(ad.isReady && owner.beginPresentation())
            ad.showAd(options.placement ?: placement.placement, options.customData ?: placement.customData, activity)
        }, owner::close, host)
    }
}
