@file:OptIn(dev.garbage.max.cmp.MaxPlatformViewApi::class, kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.garbage.max.cmp

import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import dev.garbage.max.cmp.nativead.buildIosNativeLayout
import dev.garbage.max.cmp.nativead.nativeLayoutAssets
import dev.garbage.max.cmp.nativead.privacySizeDp

import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAd
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdFormat
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdRevenueDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdView
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdViewAdaptiveType
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdViewConfiguration
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAError
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANativeAdDelegateProtocol
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANativeAdLoader
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANativeAdView
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MANativeAdViewBinder
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSNumber
import platform.Foundation.NSThread
import platform.UIKit.UIButton
import platform.UIKit.UIButtonTypeSystem
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIImageView
import platform.UIKit.UILabel
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.darwin.NSObject

private const val googleNativeViewTag = 8401L
private var googleNativeContainerFactory: ((MaxPlacement) -> UIView?)? = null

/**
 * Supply a fresh GADNativeAdView for placements using the Google iOS Native adapter.
 * Returning null uses the standard MAX renderer. Set on the main thread before preloading.
 */
public fun setMaxIosGoogleNativeContainerFactory(factory: ((MaxPlacement) -> UIView?)?) {
    check(NSThread.isMainThread) { "Configure native containers on the main thread." }
    googleNativeContainerFactory = factory
}

/** Creates a Banner controller without a Compose host. Mount its view on the platform UI thread. */
public suspend fun openMaxBannerController(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration = MaxBannerConfiguration(),
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxBannerController<UIView> = createBannerController(placement, configuration, onEvent) { selected, config, callback ->
    IosBanner(selected, config, callback)
}

internal actual fun createManagedBannerHandle(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
): MaxBannerHandle<out Any> = IosBanner(placement, configuration, onEvent)

/**
 * Creates a UIKit banner host on the main thread. Forward visibility changes to
 * [MaxEmbeddedView.setVisible] and call [MaxEmbeddedView.close] when the host leaves the UI.
 */
@MaxPlatformViewApi
public fun createMaxBanner(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
): MaxEmbeddedView<UIView> {
    check(NSThread.isMainThread) { "Create Banner views on the main thread." }
    val host = UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0))
    val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val controller = MaxBannerController<UIView>(
        create = { selected, config, callback -> IosBanner(selected, config, callback) },
        onEvent = onEvent,
        globalEvent = MaxAds::reportPlatformEvent,
        inventoryChanging = { MaxAds.inventoryChanging },
    )
    controller.bind(placement, configuration)
    owner.launch {
        controller.views.collect { child ->
            host.subviews.filterIsInstance<UIView>().forEach { it.removeFromSuperview() }
            child?.let {
                it.setFrame(host.bounds)
                it.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
                host.addSubview(it)
            }
        }
    }
    return object : MaxEmbeddedView<UIView> {
        private var closed = false
        override val view: UIView = host
        override fun setVisible(visible: Boolean) { if (!closed) owner.launch { controller.setVisible(visible) } }
        override fun refresh() { if (!closed) owner.launch { controller.enqueueRefresh() } }
        override fun close() {
            if (closed) return
            closed = true
            owner.launch {
                controller.close()
                host.subviews.filterIsInstance<UIView>().forEach { it.removeFromSuperview() }
                owner.cancel()
            }
        }
    }
}

/** Binds [lease] to a preset MAX view on the main thread. Close the binding when removing the view. */
@MaxPlatformViewApi
public fun createMaxNativeView(
    lease: MaxNativeLease,
    layout: MaxNativeLayout,
): MaxEmbeddedView<UIView> = bindNativeView(lease, layout) { it.render(layout) }

/**
 * Renders [layout] in a native MAX view using the available [widthDp] on the main thread.
 * Only one host can bind [lease] at a time. Close the returned binding when removing the view.
 */
@MaxPlatformViewApi
public fun createMaxNativeView(
    lease: MaxNativeLease,
    layout: MaxNativeAdLayout,
    widthDp: Double,
): MaxEmbeddedView<UIView> = bindNativeView(lease, layout) { it.render(layout, widthDp, lease::reportNativeSize) }

private fun bindNativeView(
    lease: MaxNativeLease,
    layout: Any,
    render: (IosNativeCreative) -> UIView?,
): MaxEmbeddedView<UIView> {
    val claimed = lease.claimPlatformBinding(layout)
    val creative = lease.creative as? IosNativeCreative
    val boundView = if (claimed && creative != null) {
        (lease.boundPlatformView as? UIView) ?: runCatching { render(creative) }.getOrNull()?.also {
            if (lease.retainPlatformView) lease.boundPlatformView = it
        }
    } else null
    if (claimed && boundView == null) {
        lease.reportRenderResult(MaxAdError(MaxAdErrorKind.Display, "MAX could not bind the native ad."))
        lease.destroy()
    }
    val host = WindowAwareView()
    if (boundView != null) {
        boundView.setFrame(host.bounds)
        boundView.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        host.addSubview(boundView)
        host.onWindowChanged = {
            if (host.window != null) {
                host.onWindowChanged = null
                lease.reportRenderResult()
            }
        }
    }
    return object : MaxEmbeddedView<UIView> {
        private var released = false
        override val view: UIView = host
        override fun setVisible(visible: Boolean) {
            this.view.hidden = !visible
        }
        override fun refresh() = Unit
        override fun close() {
            if (released) return
            released = true
            host.onWindowChanged = null
            boundView?.removeFromSuperview()
            if (claimed) lease.releasePlatformBinding()
        }
    }
}

private class IosBanner(
    private val placement: MaxPlacement,
    private val config: MaxBannerConfiguration,
    private val onEvent: (MaxAdEvent) -> Unit,
) : MaxBannerHandle<UIView> {
    private val unitId = placement.adUnitIds.requireIos()
    private val ad: MAAdView
    private val listener: IosFullScreenListener
    private var enabled = false
    private var closed = false
    private val refreshQueue = MaxBannerRefreshQueue()
    private val telemetry = MaxBannerLoadTracker(placement, unitId, config.loadTag)
    private var requestStarted: (() -> Unit)? = null
    private var windowChanged: ((Boolean) -> Unit)? = null
    private var canRequest: () -> Boolean = { false }
    private var requested = false
    private var refreshing = false
    private var retryPending = false
    private var attempt = 1
    private val host = WindowAwareView()
    override val view: UIView get() = host

    init {
        maxBannerInstances.checkCapacity(unitId)
        val size = config.size
        val format = when {
            size == MaxBannerSize.MediumRectangle -> MAAdFormat.mrec()
            config.availableWidthDp >= 728 && size == MaxBannerSize.Standard -> MAAdFormat.leader()
            else -> MAAdFormat.banner()
        }
        val adaptive = MAAdViewConfiguration.configurationWithBuilderBlock { builder ->
            if (builder == null) return@configurationWithBuilderBlock
            builder.adaptiveWidth = config.availableWidthDp.toDouble()
            when (size) {
                MaxBannerSize.AnchoredAdaptive -> builder.adaptiveType = MAAdViewAdaptiveType.MAAdViewAdaptiveTypeAnchored
                is MaxBannerSize.InlineAdaptive -> {
                    builder.adaptiveType = MAAdViewAdaptiveType.MAAdViewAdaptiveTypeInline
                    builder.inlineMaximumHeight = size.maximumHeightDp.toDouble()
                }
                else -> Unit
            }
        }
        ad = MAAdView(unitId, format, adaptive)
        @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
        val ids = MaxBannerCreativeIds<MAAd>(weak = { kotlin.native.ref.WeakReference(it)::get })
        listener = IosFullScreenListener(placement.id, ::receive, bannerIds = ids, onRequest = { id ->
            onIosMain {
                if (!closed && canRequest()) {
                    refreshQueue.started()
                    requestStarted?.invoke()
                    telemetry.start(MaxLoadOrigin.BannerAutoRefresh)
                    MaxAds.reportAdRequest(MaxAdRequest(placement.id, MaxFormat.Banner, id))
                }
            }
        })
        ad.delegate = listener
        ad.adReviewDelegate = iosAdReviewIds
        ad.revenueDelegate = listener
        ad.requestDelegate = listener
        ad.placement = placement.placement
        ad.customData = placement.customData
        placement.networkExtras.forEach { (key, value) -> ad.setExtraParameterForKey(key, value) }
        placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameterForKey(key, value.toIosValue()) }
        ad.setExtraParameterForKey("allow_pause_auto_refresh_immediately", "true")
        ad.hidden = true
        ad.backgroundColor = UIColor.whiteColor
        ad.stopAutoRefresh()
        ad.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        host.addSubview(ad)
        host.onWindowChanged = {
            syncVisibility()
            windowChanged?.invoke(host.window != null)
        }
        maxBannerInstances.register(unitId)
    }

    override fun setVisible(visible: Boolean) {
        enabled = visible
        syncVisibility()
    }

    override fun setRequestGuard(canRequest: () -> Boolean) {
        this.canRequest = canRequest
    }

    override fun observeWindow(onChange: (Boolean) -> Unit) {
        windowChanged = onChange
        onChange(host.window != null)
    }

    private fun syncVisibility() {
        if (closed) return
        val visible = enabled && canRequest() && host.window != null
        ad.hidden = !visible
        if (visible && !requested && !refreshQueue.loading) refreshQueue.enqueue()
        if (!retryPending && refreshQueue.takeIfVisible(visible)) preload()
        val shouldRefresh = !retryPending && visible && requested && config.refresh == MaxBannerRefresh.Automatic && !refreshQueue.loading
        if (refreshing != shouldRefresh) {
            refreshing = shouldRefresh
            if (refreshing) ad.startAutoRefresh() else ad.stopAutoRefresh()
        }
    }

    override fun refresh() {
        if (closed) return
        refreshQueue.enqueue()
        syncVisibility()
    }

    override fun observeRequests(onStart: () -> Unit) {
        requestStarted = onStart
    }

    override fun reportTimeout(error: MaxAdError) {
        telemetry.complete(error.toLoadResult())
    }

    override fun setRetryPending(pending: Boolean) {
        retryPending = pending
        syncVisibility()
    }

    override fun prepareAttempt(attempt: Int) { this.attempt = attempt }

    override fun preload(): Boolean {
        if (closed || refreshQueue.loading || !canRequest()) return false
        requested = true
        refreshQueue.started()
        requestStarted?.invoke()
        refreshing = false
        ad.stopAutoRefresh()
        telemetry.start(MaxLoadOrigin.Host, attempt)
        if (closed || !canRequest()) {
            refreshQueue.finished()
            telemetry.complete(MaxLoadResult.Cancelled)
            return false
        }
        try {
            ad.loadAd()
        } catch (_: Exception) {
            receive(MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Load, "MAX could not start loading a banner.")))
        }
        return true
    }

    @OptIn(MaxPlatformViewApi::class)
    private fun receive(event: MaxAdEvent) = onIosMain {
        if (!closed) {
            val terminal = event is MaxAdEvent.Loaded || event is MaxAdEvent.LoadFailed
            if (terminal) {
                refreshQueue.finished()
                telemetry.complete(
                    if (event is MaxAdEvent.LoadFailed) event.error.toLoadResult() else MaxLoadResult.Loaded,
                    (event as? MaxAdEvent.Loaded)?.ad,
                )
            }
            runMaxSafely("Banner event listener failed.") { onEvent(event) }
            if (terminal) syncVisibility()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        telemetry.complete(MaxLoadResult.Cancelled)
        requestStarted = null
        windowChanged = null
        canRequest = { false }
        ad.stopAutoRefresh()
        ad.delegate = null
        ad.adReviewDelegate = null
        ad.revenueDelegate = null
        ad.requestDelegate = null
        ad.removeFromSuperview()
        host.onWindowChanged = null
        val retired = ad
        maxBannerInstances.retire(unitId) { retired.removeFromSuperview() }
    }
}

private class WindowAwareView : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    var onWindowChanged: (() -> Unit)? = null

    override fun didMoveToWindow() {
        super.didMoveToWindow()
        onWindowChanged?.invoke()
    }
}

internal actual fun requestNativeAd(
    placement: MaxPlacement,
    onEvent: (MaxAdEvent) -> Unit,
    onResult: (MaxNativeCreative?) -> Unit,
): () -> Unit {
    val revision = MaxAds.adInventoryRevision.value
    val request = IosNativeRequest(placement, onEvent, onResult)
    // Host-provided Google view factories can synchronously change the publisher.
    if (MaxAds.inventoryChanging || !MaxAds.canRequestAds.value || revision != MaxAds.adInventoryRevision.value) {
        request.close()
        onResult(null)
        return {}
    }
    request.load()
    return request::close
}

private class IosNativeRequest(
    private val placement: MaxPlacement,
    private val event: (MaxAdEvent) -> Unit,
    result: (MaxNativeCreative?) -> Unit,
) : NSObject(), MANativeAdDelegateProtocol, MAAdRevenueDelegateProtocol {
    private val loader = MANativeAdLoader(placement.adUnitIds.requireIos())
    val googleContainer = googleNativeContainerFactory?.invoke(placement)
    private var loaded: MAAd? = null
    private var impressionReported = false
    private var instanceId: Long? = null
    val vendorExpired = MutableStateFlow(false)
    private var onResult: ((MaxNativeCreative?) -> Unit)? = result
    var closed = false
        private set

    fun load() {
        loader.nativeAdDelegate = this
        loader.adReviewDelegate = iosAdReviewIds
        loader.revenueDelegate = this
        loader.placement = placement.placement
        loader.customData = placement.customData
        placement.networkExtras.forEach { (key, value) -> loader.setExtraParameterForKey(key, value) }
        placement.localExtras.forEach { (key, value) -> loader.setLocalExtraParameterForKey(key, value.toIosValue()) }
        if (googleContainer != null) {
            googleContainer.tag = googleNativeViewTag
            loader.setLocalExtraParameterForKey("google_native_ad_view_tag", NSNumber(longLong = googleNativeViewTag))
        }
        loader.loadAd()
    }

    fun render(view: MANativeAdView, ad: MAAd): Boolean {
        if (closed) return false
        val result = loader.renderNativeAdView(view, ad)
        if (!result) {
            event(MaxAdEvent.DisplayFailed(placement.id, MaxAdError(MaxAdErrorKind.Display, "MAX could not bind the native view.")))
        }
        return result
    }

    override fun didLoadNativeAd(nativeAdView: MANativeAdView?, forAd: MAAd) = onIosMain {
        val deliver = onResult
        if (closed || deliver == null) {
            loader.destroyAd(forAd)
        } else {
            loaded = forAd
            onResult = null
            val id = MaxAds.nextInstanceId()
            instanceId = id
            event(MaxAdEvent.Loaded(placement.id, forAd.toCommon().copy(instanceId = id)))
            deliver(IosNativeCreative(this, forAd, id))
        }
    }

    override fun didFailToLoadNativeAdForAdUnitIdentifier(adUnitIdentifier: String, withError: MAError) = onIosMain {
        if (!closed && loaded == null) {
            val deliver = onResult
            event(MaxAdEvent.LoadFailed(placement.id, withError.toCommon(MaxAdErrorKind.Load)))
            close()
            deliver?.invoke(null)
        }
    }

    override fun didClickNativeAd(ad: MAAd) = onIosMain {
        if (!closed) event(MaxAdEvent.Clicked(placement.id, ad.toCommon().copy(instanceId = instanceId)))
    }

    override fun didExpireNativeAd(ad: MAAd) = onIosMain {
        if (!closed) {
            vendorExpired.value = true
            event(MaxAdEvent.Expired(placement.id))
            close()
        }
    }

    override fun didPayRevenueForAd(ad: MAAd) = onIosMain {
        if (!closed && !impressionReported) {
            impressionReported = true
            val info = ad.toCommon().copy(instanceId = instanceId)
            event(MaxAdEvent.Displayed(placement.id, info))
            maxRevenue(ad.revenue, ad.revenuePrecision)?.let { event(MaxAdEvent.Paid(placement.id, info, it)) }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        onResult = null
        loader.nativeAdDelegate = null
        loader.adReviewDelegate = null
        loader.revenueDelegate = null
        loaded?.let(loader::destroyAd)
        loaded = null
    }
}

private class IosNativeCreative(
    private val request: IosNativeRequest,
    private val ad: MAAd,
    instanceId: Long,
) : MaxNativeCreative {
    private var nativeView: MANativeAdView? = null
    override val isExpired: Boolean get() = request.closed
    override val vendorExpired get() = request.vendorExpired
    override val info: MaxNativeInfo = ad.nativeAd.let {
        MaxNativeInfo(
            ad.toCommon().copy(instanceId = instanceId), it?.title, it?.advertiser, it?.body, it?.callToAction,
            it?.starRating?.doubleValue, it?.mediaContentAspectRatio?.takeIf { ratio -> ratio > 0 },
        )
    }

    override val layoutAssets = ad.nativeAd.let {
        nativeLayoutAssets(
            info,
            hasIcon = it?.icon != null || it?.iconView != null,
            hasMedia = it?.mediaView != null || it?.mainImage != null,
        )
    }

    fun render(layout: MaxNativeAdLayout, widthDp: Double, onMeasured: (Double, Double) -> Unit): MANativeAdView? {
        if (isExpired) return null
        val view = buildIosNativeLayout(layout, layoutAssets, widthDp, request.googleContainer, onMeasured) ?: return null
        return attach(view)
    }

    fun render(layout: MaxNativeLayout): MANativeAdView? {
        if (request.closed) return null
        val view = MANativeAdView()
        val assets = IosNativeAssets(layout)
        val container = request.googleContainer
        if (container == null) {
            view.addSubview(assets)
        } else {
            container.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
            container.setFrame(view.bounds)
            container.addSubview(assets)
            view.addSubview(container)
        }
        val binder = MANativeAdViewBinder { builder ->
            if (builder == null) return@MANativeAdViewBinder
            builder.titleLabelTag = assets.title.tag
            builder.advertiserLabelTag = assets.advertiser.tag
            builder.bodyLabelTag = assets.body.tag
            builder.iconImageViewTag = assets.icon.tag
            builder.optionsContentViewTag = assets.options.tag
            builder.callToActionButtonTag = assets.cta.tag
            if (layout == MaxNativeLayout.Card) builder.mediaContentViewTag = assets.media.tag
        }
        view.bindViewsWithAdViewBinder(binder)
        return attach(view)
    }

    private fun attach(view: MANativeAdView): MANativeAdView? {
        if (!request.render(view, ad)) return null
        nativeView = view
        return view
    }

    override fun close() {
        request.close()
        nativeView?.hidden = true
        nativeView = null
    }
}

internal class IosNativeAssets(private val layout: MaxNativeLayout) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    private val disclosure = UILabel().apply { text = "Ad"; font = UIFont.systemFontOfSize(11.0) }
    val title = UILabel().apply { tag = 1; font = UIFont.boldSystemFontOfSize(15.0); numberOfLines = 2 }
    val advertiser = UILabel().apply { tag = 2; font = UIFont.systemFontOfSize(12.0) }
    val body = UILabel().apply { tag = 3; font = UIFont.systemFontOfSize(14.0); numberOfLines = 2 }
    val icon = UIImageView().apply { tag = 4 }
    val options = UIView().apply { tag = 5 }
    val cta = UIButton.buttonWithType(UIButtonTypeSystem).apply { tag = 6 }
    val media = UIView().apply { tag = 7 }

    init {
        autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        backgroundColor = UIColor.whiteColor
        listOf(disclosure, title, advertiser, body).forEach {
            it.textColor = UIColor.blackColor
            addSubview(it)
        }
        listOf(icon, options, cta).forEach { addSubview(it) }
        if (layout == MaxNativeLayout.Card) addSubview(media)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        val width = bounds.useContents { size.width }
        val height = bounds.useContents { size.height }
        val textWidth = (width - 104).coerceAtLeast(0.0)
        val innerWidth = (width - 24).coerceAtLeast(0.0)
        disclosure.setFrame(CGRectMake(60.0, 6.0, textWidth, 14.0))
        title.setFrame(CGRectMake(60.0, 20.0, textWidth, 34.0))
        advertiser.setFrame(CGRectMake(60.0, 54.0, textWidth, 16.0))
        body.setFrame(CGRectMake(12.0, 72.0, innerWidth, 38.0))
        icon.setFrame(CGRectMake(12.0, 14.0, 40.0, 40.0))
        val privacy = privacySizeDp.toDouble()
        options.setFrame(CGRectMake((width - 8.0 - privacy).coerceAtLeast(0.0), 12.0, privacy, privacy))
        if (layout == MaxNativeLayout.Card) {
            media.setFrame(CGRectMake(12.0, 114.0, innerWidth, (height - 164).coerceAtLeast(0.0)))
        }
        cta.setFrame(CGRectMake(12.0, (height - 47).coerceAtLeast(0.0), innerWidth, 44.0))
    }
}
