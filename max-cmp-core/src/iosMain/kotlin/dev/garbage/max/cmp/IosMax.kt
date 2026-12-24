@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.garbage.max.cmp

import swiftPMImport.io.github.garbagecan1024.max.cmp.core.ALConsentFlowUserGeography
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.ALMediationProviderMAX
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.ALPrivacySettings
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.ALSdk
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.ALSdkInitializationConfiguration
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAd
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdViewAdDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdRevenueDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdRequestDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdExpirationDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdLoadState
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdWaterfallInfo
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAppOpenAd
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAError
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAInterstitialAd
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAMediatedNetworkInfo
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANetworkResponseInfo
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAReward
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MARewardedAd
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MARewardedAdDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MASegment
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MASegmentCollection
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPConsentForm
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPConsentInformation
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPConsentStatusNotRequired
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPConsentStatusObtained
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPConsentStatusRequired
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPDebugGeographyDisabled
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPDebugGeographyEEA
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPDebugGeographyOther
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPDebugGeographyRegulatedUSState
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPDebugSettings
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPPrivacyOptionsRequirementStatusNotRequired
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPPrivacyOptionsRequirementStatusRequired
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.UMPRequestParameters
import kotlinx.cinterop.useContents
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import platform.AppTrackingTransparency.ATTrackingManager
import platform.AppTrackingTransparency.ATTrackingManagerAuthorizationStatusAuthorized
import platform.AppTrackingTransparency.ATTrackingManagerAuthorizationStatusDenied
import platform.AppTrackingTransparency.ATTrackingManagerAuthorizationStatusNotDetermined
import platform.AppTrackingTransparency.ATTrackingManagerAuthorizationStatusRestricted
import platform.Foundation.NSBundle
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.Foundation.NSURL
import platform.darwin.NSObject
import platform.Foundation.NSThread
import platform.UIKit.UIApplication
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.math.roundToLong

internal actual fun maxPlatform(): MaxPlatform = IosMax

private object IosMax : MaxPlatform {
    private val rewardedUnits = mutableMapOf<String, IosRewardedUnit>()
    override val foreground = callbackFlow {
        val center = NSNotificationCenter.defaultCenter
        val active = center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
            trySend(true)
        }
        val background = center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
            trySend(false)
        }
        trySend(UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive)
        awaitClose {
            onIosMain {
                center.removeObserver(active)
                center.removeObserver(background)
            }
        }
    }
    private val sdk: ALSdk get() = ALSdk.shared()
    private val ump: UMPConsentInformation get() = UMPConsentInformation.sharedInstance
    override val hasPresentationHost: Boolean get() = maxPresenter() != null
    private var memoryObserving = false
    private var memoryWasTrimmed = false

    private fun observeMemory() {
        if (memoryObserving) return
        memoryObserving = true
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidReceiveMemoryWarningNotification, null, NSOperationQueue.mainQueue) {
            memoryWasTrimmed = true
            MaxAds.nativeFeeds.reportSystemMemoryPressure(MaxNativeMemoryPressure.Critical)
        }
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
            if (memoryWasTrimmed) {
                memoryWasTrimmed = false
                MaxAds.nativeFeeds.reportSystemMemoryPressure(MaxNativeMemoryPressure.Normal)
            }
        }
    }

    override fun start(config: MaxConfiguration, options: MaxStartupOptions, onReady: (MaxInitializationState.Ready) -> Unit) {
        val adUnits = options.adUnits.map(::adUnitId).distinct()
        observeMemory()
        val builder = ALSdkInitializationConfiguration.builderWithSdkKey(config.sdkKey)
        builder.mediationProvider = ALMediationProviderMAX
        builder.testDeviceAdvertisingIdentifiers = config.testDeviceAdvertisingIds
        if (adUnits.isNotEmpty()) builder.adUnitIdentifiers = adUnits
        if (config.publisher.segments.isNotEmpty()) {
            val segments = MASegmentCollection.builder()
            config.publisher.segments.forEach { (key, values) ->
                segments.addSegment(MASegment(NSNumber(int = key), values.map { NSNumber(int = it) }))
            }
            builder.segmentCollection = segments.build()
        }
        val configuration = builder.build()
        val nativeSettings = sdk.settings
        val settings = nativeSettings.termsAndPrivacyPolicyFlowSettings
        initializeWithManagedConsent(
            flow = options.managedConsent,
            url = { NSURL(string = it) },
            defaultGeography = ALConsentFlowUserGeography.ALConsentFlowUserGeographyUnknown,
            gdprGeography = ALConsentFlowUserGeography.ALConsentFlowUserGeographyGDPR,
            read = {
                MaxManagedConsentSettings(
                    settings.enabled, settings.privacyPolicyURL, settings.termsOfServiceURL,
                    settings.showTermsAndPrivacyPolicyAlertInGDPR, settings.debugUserGeography,
                )
            },
            write = { values ->
                settings.privacyPolicyURL = values.privacyPolicy
                settings.termsOfServiceURL = values.termsOfService
                settings.showTermsAndPrivacyPolicyAlertInGDPR = values.showTermsInGdpr
                settings.debugUserGeography = values.geography
                settings.enabled = values.enabled
            },
        ) {
            initializeWithNativeSettings(
                config, nativeSettings.userIdentifier, nativeSettings.muted, nativeSettings.verboseLoggingEnabled,
                setPublisher = ::setPublisherId,
                setMuted = ::setMuted,
                setVerbose = { nativeSettings.verboseLoggingEnabled = it },
            ) {
                sdk.initializeWithConfiguration(configuration) {
                    val result = it ?: sdk.configuration
                    onReady(MaxInitializationState.Ready(result.countryCode, result.isTestModeEnabled()))
                }
            }
        }
    }

    override val sdkVersion: String get() = ALSdk.version

    override fun showCreativeDebugger() = sdk.showCreativeDebugger()

    override fun managedPrivacyOptionsAvailable(): Boolean =
        sdk.configuration.consentFlowUserGeography == ALConsentFlowUserGeography.ALConsentFlowUserGeographyGDPR && sdk.cmpService.hasSupportedCMP()

    override fun showManagedPrivacyOptions(completed: (MaxAdError?) -> Unit) {
        if (!hasPresentationHost) return completed(noConsentHost())
        sdk.cmpService.showCMPForExistingUserWithCompletion { error ->
            completed(error?.let { MaxAdError(MaxAdErrorKind.Consent, it.message, it.code, it.cmpCode, it.cmpMessage) })
        }
    }

    override fun showMediationDebugger() = sdk.showMediationDebugger()

    override fun mediatedNetworks(): List<MaxMediatedNetwork> =
        sdk.availableMediatedNetworks.filterIsInstance<MAMediatedNetworkInfo>().map { it.toCommon() }

    override fun setPublisherId(id: String?) {
        sdk.settings.userIdentifier = id
    }

    override fun privacySnapshot(): MaxPrivacy = MaxPrivacy(
        hasUserConsent = if (ALPrivacySettings.isUserConsentSet()) ALPrivacySettings.hasUserConsent() else null,
        doNotSell = if (ALPrivacySettings.isDoNotSellSet()) ALPrivacySettings.isDoNotSell() else null,
    )

    override fun setPrivacy(privacy: MaxPrivacy) {
        privacy.hasUserConsent?.let { ALPrivacySettings.setHasUserConsent(it) }
        privacy.doNotSell?.let { ALPrivacySettings.setDoNotSell(it) }
    }

    override fun setMuted(muted: Boolean) {
        sdk.settings.muted = muted
    }

    override fun consentState(): MaxConsentState = MaxConsentState(
        status = when (ump.consentStatus) {
            UMPConsentStatusRequired -> MaxConsentStatus.Required
            UMPConsentStatusNotRequired -> MaxConsentStatus.NotRequired
            UMPConsentStatusObtained -> MaxConsentStatus.Obtained
            else -> MaxConsentStatus.Unknown
        },
        privacyOptions = when (ump.privacyOptionsRequirementStatus) {
            UMPPrivacyOptionsRequirementStatusRequired -> MaxPrivacyOptionsStatus.Required
            UMPPrivacyOptionsRequirementStatusNotRequired -> MaxPrivacyOptionsStatus.NotRequired
            else -> MaxPrivacyOptionsStatus.Unknown
        },
        canRequestAds = ump.canRequestAds,
    )

    override fun validateConsentConfiguration(config: MaxConsentConfiguration): MaxAdError? {
        val expectedAppId = config.expectedGoogleAppId ?: return null
        return if (platform.Foundation.NSBundle.mainBundle.objectForInfoDictionaryKey("GADApplicationIdentifier") == expectedAppId) null
        else MaxAdError(MaxAdErrorKind.Configuration, "The Google UMP app ID does not match Info.plist.")
    }

    override val consentInfoRequiresHost = false
    override val trackingPromptAvailable get() = NSBundle.mainBundle.objectForInfoDictionaryKey("NSUserTrackingUsageDescription") != null
    override val trackingForeground get() =
        UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive && hasPresentationHost

    override fun updateConsent(config: MaxConsentConfiguration, completed: (MaxAdError?) -> Unit) {
        val parameters = UMPRequestParameters().apply { tagForUnderAgeOfConsent = config.tagForUnderAgeOfConsent }
        if (config.debugGeography != MaxConsentDebugGeography.Default || config.testDeviceHashedIds.isNotEmpty()) {
            parameters.debugSettings = UMPDebugSettings().apply {
                geography = when (config.debugGeography) {
                    MaxConsentDebugGeography.Default -> UMPDebugGeographyDisabled
                    MaxConsentDebugGeography.Eea -> UMPDebugGeographyEEA
                    MaxConsentDebugGeography.NotEea -> UMPDebugGeographyOther
                    MaxConsentDebugGeography.RegulatedUsState -> UMPDebugGeographyRegulatedUSState
                }
                testDeviceIdentifiers = config.testDeviceHashedIds
            }
        }
        ump.requestConsentInfoUpdateWithParameters(parameters) { error ->
            onIosMain { completed(error?.toConsentError()) }
        }
    }

    override fun presentConsentForm(completed: (MaxAdError?) -> Unit) {
        val host = maxPresenter() ?: return completed(noConsentHost())
        UMPConsentForm.loadAndPresentIfRequiredFromViewController(host) { completed(it?.toConsentError()) }
    }

    override fun showPrivacyOptions(completed: (MaxAdError?) -> Unit) {
        val host = maxPresenter() ?: return completed(noConsentHost())
        UMPConsentForm.presentPrivacyOptionsFormFromViewController(host) { completed(it?.toConsentError()) }
    }

    override fun resetConsent() = ump.reset()

    override fun trackingAuthorization(): MaxTrackingAuthorization =
        when (ATTrackingManager.trackingAuthorizationStatus) {
            ATTrackingManagerAuthorizationStatusNotDetermined -> MaxTrackingAuthorization.NotDetermined
            ATTrackingManagerAuthorizationStatusAuthorized -> MaxTrackingAuthorization.Authorized
            ATTrackingManagerAuthorizationStatusDenied -> MaxTrackingAuthorization.Denied
            ATTrackingManagerAuthorizationStatusRestricted -> MaxTrackingAuthorization.Restricted
            else -> MaxTrackingAuthorization.Unavailable
        }

    override fun requestTrackingAuthorization(completed: (MaxTrackingAuthorization) -> Unit) {
        if (maxPresenter() == null || NSBundle.mainBundle.objectForInfoDictionaryKey("NSUserTrackingUsageDescription") == null) {
            completed(trackingAuthorization())
            return
        }
        ATTrackingManager.requestTrackingAuthorizationWithCompletionHandler { completed(trackingAuthorization()) }
    }

    override fun adUnitId(ids: MaxAdUnitIds): String = ids.requireIos()

    override fun fullscreen(
        format: MaxFormat,
        unitId: String,
        placement: MaxPlacement,
        onEvent: (MaxAdEvent) -> Unit,
        onRequest: (String) -> Unit,
        onReloadExpired: (MaxAdInfo) -> Unit,
    ): MaxFullScreenDriver {
        val listener = IosFullScreenListener(placement.id, onEvent, onRequest, onReloadExpired)
        return when (format) {
            MaxFormat.Interstitial -> {
                val ad = MAInterstitialAd(unitId)
                ad.delegate = listener
                ad.adReviewDelegate = iosAdReviewIds
                ad.revenueDelegate = listener
                ad.requestDelegate = listener
                ad.expirationDelegate = listener
                placement.networkExtras.forEach { (key, value) -> ad.setExtraParameterForKey(key, value) }
                placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameterForKey(key, value.toIosValue()) }
                IosFullScreenDriver(listener, ad::isReady, ad::isShowing, ad::loadAd, { presenter, options ->
                    ad.showAdForPlacement(options.placement ?: placement.placement, options.customData ?: placement.customData, presenter)
                }, {
                    ad.delegate = null
                    ad.adReviewDelegate = null
                    ad.revenueDelegate = null
                    ad.requestDelegate = null
                    ad.expirationDelegate = null
                })
            }
            MaxFormat.Rewarded -> rewardedUnits.getOrPut(unitId) { IosRewardedUnit(unitId) }
                .open(placement, onEvent, onRequest, onReloadExpired)
            MaxFormat.AppOpen -> {
                val ad = MAAppOpenAd(unitId)
                ad.delegate = listener
                ad.adReviewDelegate = iosAdReviewIds
                ad.revenueDelegate = listener
                ad.requestDelegate = listener
                ad.expirationDelegate = listener
                placement.networkExtras.forEach { (key, value) -> ad.setExtraParameterForKey(key, value) }
                placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameterForKey(key, value.toIosValue()) }
                IosFullScreenDriver(listener, ad::isReady, ad::isShowing, ad::loadAd, { _, options ->
                    ad.showAdForPlacement(options.placement ?: placement.placement, options.customData ?: placement.customData)
                }, {
                    ad.delegate = null
                    ad.adReviewDelegate = null
                    ad.revenueDelegate = null
                    ad.requestDelegate = null
                    ad.expirationDelegate = null
                })
            }
            else -> error("Unsupported native full-screen format: $format")
        }
    }
}

private class IosFullScreenDriver(
    private var listener: IosFullScreenListener?,
    private val ready: () -> Boolean,
    private val showing: () -> Boolean,
    private val request: () -> Unit,
    private val display: (UIViewController, MaxFullScreenShowOptions) -> Unit,
    private val unbind: () -> Unit,
) : MaxFullScreenDriver {
    override val isReady: Boolean get() = ready()
    override val isShowing: Boolean get() = showing()
    override suspend fun load() = request()
    override fun show(): Boolean = show(MaxFullScreenShowOptions())
    override fun show(options: MaxFullScreenShowOptions): Boolean {
        val presenter = maxPresenter() ?: return false
        display(presenter, options)
        return true
    }
    override fun close() {
        unbind()
        listener = null
    }
}

internal class IosFullScreenListener(
    private val placementId: String,
    private val event: (MaxAdEvent) -> Unit,
    private val onRequest: (String) -> Unit = {},
    private val onReloadExpired: (MaxAdInfo) -> Unit = {},
    private val bannerIds: MaxBannerCreativeIds<MAAd>? = null,
) : NSObject(), MAAdViewAdDelegateProtocol, MARewardedAdDelegateProtocol, MAAdRevenueDelegateProtocol,
    MAAdRequestDelegateProtocol, MAAdExpirationDelegateProtocol {
    private fun report(ad: MAAd, value: MaxAdEvent) {
        if (bannerIds == null) event(value)
        else onIosMain { event(value.withInstanceId(bannerIds[ad])) }
    }

    override fun didStartAdRequestForAdUnitIdentifier(adUnitIdentifier: String) = onRequest(adUnitIdentifier)
    override fun didReloadExpiredAd(expiredAd: MAAd, withNewAd: MAAd) = onReloadExpired(withNewAd.toCommon())

    override fun didExpandAd(ad: MAAd) = report(ad, MaxAdEvent.Expanded(placementId, ad.toCommon()))
    override fun didCollapseAd(ad: MAAd) = report(ad, MaxAdEvent.Collapsed(placementId, ad.toCommon()))

    override fun didLoadAd(ad: MAAd) = report(ad, MaxAdEvent.Loaded(placementId, ad.toCommon()))

    override fun didFailToLoadAdForAdUnitIdentifier(adUnitIdentifier: String, withError: MAError) =
        event(MaxAdEvent.LoadFailed(placementId, withError.toCommon(MaxAdErrorKind.Load)))

    override fun didFailToDisplayAd(ad: MAAd, withError: MAError) =
        event(MaxAdEvent.DisplayFailed(placementId, withError.toCommon(MaxAdErrorKind.Display)))

    override fun didDisplayAd(ad: MAAd) = report(ad, MaxAdEvent.Displayed(placementId, ad.toCommon()))
    override fun didHideAd(ad: MAAd) = report(ad, MaxAdEvent.Dismissed(placementId, ad.toCommon()))
    override fun didClickAd(ad: MAAd) = report(ad, MaxAdEvent.Clicked(placementId, ad.toCommon()))

    override fun didRewardUserForAd(ad: MAAd, withReward: MAReward) =
        event(MaxAdEvent.RewardEarned(placementId, MaxReward(withReward.amount, withReward.label)))

    override fun didPayRevenueForAd(ad: MAAd) {
        val value = maxRevenue(ad.revenue, ad.revenuePrecision) ?: return
        report(ad, MaxAdEvent.Paid(placementId, ad.toCommon(), value))
    }
}

internal fun onIosMain(action: () -> Unit) {
    if (NSThread.isMainThread) action() else dispatch_async(dispatch_get_main_queue(), action)
}

internal fun maxPresenter(): UIViewController? {
    val roots = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .filter { it.activationState == UISceneActivationStateForegroundActive }
        .flatMap { it.windows.filterIsInstance<UIWindow>() }
        .filter { it.isKeyWindow() && !it.hidden && it.alpha > 0.0 }
        .map { it.rootViewController }
    return resolveIosPresenter(roots)
}

internal fun resolveIosPresenter(roots: List<UIViewController?>): UIViewController? {
    // A process-level request has no scene identity. Never guess between foreground windows.
    var current = roots.singleOrNull() ?: return null
    while (true) {
        if (current.isBeingDismissed()) return null
        val presented = current.presentedViewController ?: return current
        current = presented
    }
}

private fun noConsentHost() = MaxAdError(MaxAdErrorKind.NoHost, "A foreground view controller is required for UMP.")
private fun NSError.toConsentError() = MaxAdError(MaxAdErrorKind.Consent, localizedDescription, code)

internal fun MAError.toCommon(kind: MaxAdErrorKind): MaxAdError =
    MaxAdError(kind, message, code, mediatedNetworkErrorCode, mediatedNetworkErrorMessage, waterfall?.toCommon())

internal fun MAAd.toCommon(): MaxAdInfo = MaxAdInfo(
    adUnitIdentifier, networkName, networkPlacement, placement, creativeIdentifier, waterfall.toCommon(),
    requestLatency.toMillis(), DSPName, DSPIdentifier, iosAdReviewIds[this],
    size.useContents { width.toInt() }, size.useContents { height.toInt() },
)

private fun MAMediatedNetworkInfo.toCommon(): MaxMediatedNetwork =
    MaxMediatedNetwork(name, adapterClassName, adapterVersion, sdkVersion, maxAdapterStatus(initializationStatus.toInt()))

// The shared iOS metadata sees an open set of expect enum entries.
private fun MAAdLoadState.toCommon(): MaxNetworkLoadState = when {
    this == MAAdLoadState.MAAdLoadStateAdLoadNotAttempted -> MaxNetworkLoadState.NotAttempted
    this == MAAdLoadState.MAAdLoadStateAdLoaded -> MaxNetworkLoadState.Loaded
    this == MAAdLoadState.MAAdLoadStateAdFailedToLoad -> MaxNetworkLoadState.Failed
    else -> MaxNetworkLoadState.Unknown
}

private fun MAAdWaterfallInfo.toCommon(): MaxWaterfall = MaxWaterfall(
    name, testName, latency.toMillis(),
    networkResponses.filterIsInstance<MANetworkResponseInfo>().map {
        MaxNetworkResponse(
            it.adLoadState.toCommon(),
            it.mediatedNetwork.toCommon(), it.latency.toMillis(), it.isBidding(),
            it.error?.code, it.error?.message,
        )
    },
)

private fun Double.toMillis(): Long = (this * 1_000).roundToLong()

internal fun MaxLocalExtra.toIosValue(): Any = when (this) {
    is MaxLocalExtra.Text -> value
    is MaxLocalExtra.TextList -> values.toList()
    is MaxLocalExtra.WholeNumber -> NSNumber(longLong = value)
    is MaxLocalExtra.Decimal -> NSNumber(double = value)
    is MaxLocalExtra.Flag -> NSNumber(bool = value)
}

private class IosRewardedUnit(unit: String) : NSObject(), MARewardedAdDelegateProtocol,
    MAAdRevenueDelegateProtocol, MAAdRequestDelegateProtocol, MAAdExpirationDelegateProtocol {
    private val ad = MARewardedAd.sharedWithAdUnitIdentifier(unit)
    private var extras = emptySet<String>()
    private var localExtras = emptySet<String>()
    // MARewardedAd has process-wide shared ownership and no destroy/cancel API. Keep its
    // listener and quarantine across zero owners; a new wrapper must not adopt an old load.
    private val routes = MaxRewardedRoutes<MAAd>(keepNativeStateOnEmpty = true) {
        extras.forEach { ad.setExtraParameterForKey(it, null) }
        localExtras.forEach { ad.setLocalExtraParameterForKey(it, null) }
        extras = emptySet()
        localExtras = emptySet()
    }
    init {
        ad.delegate = this
        ad.adReviewDelegate = iosAdReviewIds
        ad.revenueDelegate = this
        ad.requestDelegate = this
        ad.expirationDelegate = this
    }
    override fun didStartAdRequestForAdUnitIdentifier(adUnitIdentifier: String) = onIosMain { routes.requested(adUnitIdentifier) }
    override fun didReloadExpiredAd(expiredAd: MAAd, withNewAd: MAAd) = onIosMain { routes.expired(expiredAd, withNewAd, withNewAd.toCommon()) }
    override fun didLoadAd(ad: MAAd) = onIosMain { routes.loaded(ad, ad.toCommon()) }
    override fun didFailToLoadAdForAdUnitIdentifier(adUnitIdentifier: String, withError: MAError) = onIosMain { routes.failed(withError.toCommon(MaxAdErrorKind.Load)) }
    override fun didFailToDisplayAd(ad: MAAd, withError: MAError) = onIosMain { routes.event(ad) { MaxAdEvent.DisplayFailed(it, withError.toCommon(MaxAdErrorKind.Display)) } }
    override fun didDisplayAd(ad: MAAd) = onIosMain { routes.event(ad) { MaxAdEvent.Displayed(it, ad.toCommon()) } }
    override fun didHideAd(ad: MAAd) = onIosMain { routes.event(ad) { MaxAdEvent.Dismissed(it, ad.toCommon()) } }
    override fun didClickAd(ad: MAAd) = onIosMain { routes.event(ad) { MaxAdEvent.Clicked(it, ad.toCommon()) } }
    override fun didRewardUserForAd(ad: MAAd, withReward: MAReward) = onIosMain { routes.event(ad) { MaxAdEvent.RewardEarned(it, MaxReward(withReward.amount, withReward.label)) } }
    override fun didPayRevenueForAd(ad: MAAd) = onIosMain {
        maxRevenue(ad.revenue, ad.revenuePrecision)?.let { value -> routes.event(ad) { MaxAdEvent.Paid(it, ad.toCommon(), value) } }
    }
    fun open(placement: MaxPlacement, event: (MaxAdEvent) -> Unit, request: (String) -> Unit,
        expired: (MaxAdInfo) -> Unit): MaxFullScreenDriver {
        val owner = routes.open(placement, event, request, expired)
        return object : MaxFullScreenDriver {
            override val isReady get() = owner.isReady && ad.isReady()
            override val isShowing get() = ad.isShowing()
            override suspend fun load() {
                owner.beginSharedRequest { !ad.isLoading() && !ad.isReady() && !ad.isShowing() }
                try {
                    (extras - placement.networkExtras.keys).forEach { ad.setExtraParameterForKey(it, null) }
                    (localExtras - placement.localExtras.keys).forEach { ad.setLocalExtraParameterForKey(it, null) }
                    extras = placement.networkExtras.keys.toSet()
                    localExtras = placement.localExtras.keys.toSet()
                    placement.networkExtras.forEach { (key, value) -> ad.setExtraParameterForKey(key, value) }
                    placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameterForKey(key, value.toIosValue()) }
                    ad.loadAd()
                } catch (failure: Exception) {
                    routes.failed(MaxAdError(MaxAdErrorKind.Load, "MAX could not start the rewarded request."), synchronous = true)
                }
            }
            override fun show() = show(MaxFullScreenShowOptions())
            override fun show(options: MaxFullScreenShowOptions): Boolean {
                val presenter = maxPresenter() ?: return false
                if (!ad.isReady() || !owner.beginPresentation()) return false
                ad.showAdForPlacement(options.placement ?: placement.placement, options.customData ?: placement.customData, presenter)
                return true
            }
            override fun close() = owner.close()
        }
    }
}
