@file:OptIn(dev.garbage.max.cmp.MaxPlatformViewApi::class)

package dev.garbage.max.cmp

import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import dev.garbage.max.cmp.nativead.buildAndroidNativeLayout
import dev.garbage.max.cmp.nativead.nativeLayoutAssets

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.applovin.mediation.MaxAd
import com.applovin.mediation.MaxAdFormat
import com.applovin.mediation.MaxAdViewAdListener
import com.applovin.mediation.MaxAdViewConfiguration
import com.applovin.mediation.MaxError
import com.applovin.mediation.ads.MaxAdView
import com.applovin.mediation.nativeAds.MaxNativeAdLoader
import com.applovin.mediation.nativeAds.MaxNativeAdListener
import com.applovin.mediation.nativeAds.MaxNativeAdView
import com.applovin.mediation.nativeAds.MaxNativeAdViewBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** Creates a Banner controller without a Compose host. Mount its view on the platform UI thread. */
public suspend fun openMaxBannerController(
    context: Context,
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration = MaxBannerConfiguration(),
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxBannerController<View> = createBannerController(placement, configuration, onEvent) { selected, config, callback ->
    AndroidBanner(context, selected, config, callback)
}

internal actual fun createManagedBannerHandle(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
): MaxBannerHandle<out Any> = AndroidBanner(maxBannerContext(), placement, configuration, onEvent)

/**
 * Creates a Android banner host on the main thread. Forward visibility changes to
 * [MaxEmbeddedView.setVisible] and call [MaxEmbeddedView.close] when the host leaves the UI.
 */
@MaxPlatformViewApi
public fun createMaxBanner(
    context: Context,
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    onEvent: (MaxAdEvent) -> Unit,
): MaxEmbeddedView<View> {
    check(Looper.myLooper() == Looper.getMainLooper()) { "Create Banner views on the main thread." }
    val host = FrameLayout(context)
    val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val controller = MaxBannerController<View>(
        create = { selected, config, callback -> AndroidBanner(context, selected, config, callback) },
        onEvent = onEvent,
        globalEvent = MaxAds::reportPlatformEvent,
        inventoryChanging = { MaxAds.inventoryChanging },
    )
    controller.bind(placement, configuration)
    owner.launch {
        controller.views.collect { child ->
            host.removeAllViews()
            child?.let { host.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        }
    }
    return object : MaxEmbeddedView<View> {
        private var closed = false
        override val view: View = host
        override fun setVisible(visible: Boolean) { if (!closed) owner.launch { controller.setVisible(visible) } }
        override fun refresh() { if (!closed) owner.launch { controller.enqueueRefresh() } }
        override fun close() {
            if (closed) return
            closed = true
            owner.launch {
                controller.close()
                host.removeAllViews()
                owner.cancel()
            }
        }
    }
}

/** Binds [lease] to a preset MAX view on the main thread. Close the binding when removing the view. */
@MaxPlatformViewApi
public fun createMaxNativeView(
    context: Context,
    lease: MaxNativeLease,
    layout: MaxNativeLayout,
): MaxEmbeddedView<View> = bindNativeView(context, lease, layout) { it.render(context, layout) }

/**
 * Renders [layout] in a native MAX view using the available [widthDp] on the main thread.
 * Only one host can bind [lease] at a time. Close the returned binding when removing the view.
 */
@MaxPlatformViewApi
public fun createMaxNativeView(
    context: Context,
    lease: MaxNativeLease,
    layout: MaxNativeAdLayout,
    widthDp: Double,
): MaxEmbeddedView<View> = bindNativeView(context, lease, layout) { it.render(context, layout, widthDp) }

private fun bindNativeView(
    context: Context,
    lease: MaxNativeLease,
    layout: Any,
    render: (AndroidNativeCreative) -> View?,
): MaxEmbeddedView<View> {
    val retained = lease.boundPlatformView as? View
    val claimed = lease.claimPlatformBinding(layout, compatibleHost = retained == null || retained.context === context)
    val creative = lease.creative as? AndroidNativeCreative
    val boundView = if (claimed && creative != null) {
        retained ?: runCatching { render(creative) }.getOrNull()?.also {
            if (lease.retainPlatformView) lease.boundPlatformView = it
        }
    } else null
    if (claimed && boundView == null) {
        lease.reportRenderResult(MaxAdError(MaxAdErrorKind.Display, "MAX could not bind the native ad."))
        lease.destroy()
    }
    val retainedHost = if (boundView != null && lease.retainPlatformView) FrameLayout(context).apply {
        addView(boundView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    } else null
    val host = retainedHost ?: boundView ?: View(context)
    val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            view.removeOnAttachStateChangeListener(this)
            lease.reportRenderResult()
        }
        override fun onViewDetachedFromWindow(view: View) = Unit
    }
    boundView?.addOnAttachStateChangeListener(attachment)
    if (boundView?.isAttachedToWindow == true) attachment.onViewAttachedToWindow(boundView)
    return object : MaxEmbeddedView<View> {
        private var released = false
        override val view: View = host
        override fun setVisible(visible: Boolean) {
            this.view.visibility = if (visible) View.VISIBLE else View.GONE
        }
        override fun refresh() = Unit
        override fun close() {
            if (released) return
            released = true
            boundView?.removeOnAttachStateChangeListener(attachment)
            retainedHost?.removeAllViews()
            if (claimed) lease.releasePlatformBinding()
        }
    }
}

/** During detach View still reports its previous window until after onDetachedFromWindow. */
internal open class AndroidBannerWindow(context: Context) : FrameLayout(context) {
    private var attached = false
    var bannerWindowVisible: Boolean = false
        private set

    protected open fun onBannerWindowChanged(visible: Boolean) = Unit

    private fun updateWindow(visible: Boolean) {
        if (bannerWindowVisible == visible) return
        bannerWindowVisible = visible
        onBannerWindowChanged(visible)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        updateWindow(windowVisibility == VISIBLE && isShown)
    }

    override fun onDetachedFromWindow() {
        attached = false
        updateWindow(false)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateWindow(attached && visibility == VISIBLE && isShown)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        updateWindow(attached && isVisible)
    }
}

private class AndroidBanner(
    context: Context,
    private val placement: MaxPlacement,
    private val config: MaxBannerConfiguration,
    private val onEvent: (MaxAdEvent) -> Unit,
) : AndroidBannerWindow(context), MaxBannerHandle<View> {
    private val unitId = placement.adUnitIds.requireAndroid()
    private val ad: MaxAdView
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
    override val view: View get() = this

    init {
        maxBannerInstances.checkCapacity(unitId)
        val format = when {
            config.size == MaxBannerSize.MediumRectangle -> MaxAdFormat.MREC
            config.availableWidthDp >= 728 && config.size == MaxBannerSize.Standard -> MaxAdFormat.LEADER
            else -> MaxAdFormat.BANNER
        }
        val adaptive = MaxAdViewConfiguration.builder().setAdaptiveWidth(config.availableWidthDp)
        when (val size = config.size) {
            MaxBannerSize.AnchoredAdaptive -> adaptive.setAdaptiveType(MaxAdViewConfiguration.AdaptiveType.ANCHORED)
            is MaxBannerSize.InlineAdaptive -> adaptive.setAdaptiveType(MaxAdViewConfiguration.AdaptiveType.INLINE)
                .setInlineMaximumHeight(size.maximumHeightDp)
            else -> Unit
        }
        ad = MaxAdView(unitId, format, adaptive.build())
        val ids = MaxBannerCreativeIds<MaxAd>(weak = { java.lang.ref.WeakReference(it)::get })
        val listener = object : AndroidFullScreenListener(placement.id, ids, ::receive), MaxAdViewAdListener {
            override fun onAdExpanded(ad: MaxAd) = report(ad, MaxAdEvent.Expanded(placement.id, ad.toCommon()))
            override fun onAdCollapsed(ad: MaxAd) = report(ad, MaxAdEvent.Collapsed(placement.id, ad.toCommon()))
        }
        ad.setListener(listener)
        ad.setRevenueListener(listener::onRevenue)
        ad.setRequestListener { id ->
            onAndroidMain {
                if (!closed && canRequest()) {
                    refreshQueue.started()
                    requestStarted?.invoke()
                    telemetry.start(MaxLoadOrigin.BannerAutoRefresh)
                    MaxAds.reportAdRequest(MaxAdRequest(placement.id, MaxFormat.Banner, id))
                }
            }
        }
        ad.setAdReviewListener(androidAdReviewIds)
        ad.placement = placement.placement
        ad.setCustomData(placement.customData)
        placement.networkExtras.forEach(ad::setExtraParameter)
        placement.localExtras.forEach { (key, value) -> ad.setLocalExtraParameter(key, value.toAndroidValue()) }
        ad.setExtraParameter("allow_pause_auto_refresh_immediately", "true")
        ad.visibility = View.INVISIBLE
        ad.setBackgroundColor(Color.WHITE)
        ad.stopAutoRefresh()
        addView(ad, LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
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
        onChange(bannerWindowVisible)
    }

    override fun onBannerWindowChanged(visible: Boolean) {
        syncVisibility()
        windowChanged?.invoke(visible)
    }

    private fun syncVisibility() {
        if (closed) return
        val visible = enabled && canRequest() && bannerWindowVisible
        ad.visibility = if (visible) View.VISIBLE else View.INVISIBLE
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
    private fun receive(event: MaxAdEvent) = onAndroidMain {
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
        ad.setListener(null)
        ad.setRevenueListener(null)
        ad.setRequestListener(null)
        ad.setAdReviewListener(null)
        removeAllViews()
        val retired = ad
        maxBannerInstances.retire(unitId) { retired.destroy() }
    }
}

internal actual fun requestNativeAd(
    placement: MaxPlacement,
    onEvent: (MaxAdEvent) -> Unit,
    onResult: (MaxNativeCreative?) -> Unit,
): () -> Unit {
    val unit = placement.adUnitIds.requireAndroid()
    val loader = MaxNativeAdLoader(unit)
    var closed = false
    var loaded: MaxAd? = null
    var impressionReported = false
    var instanceId: Long? = null
    val vendorExpired = MutableStateFlow(false)
    fun close() {
        if (closed) return
        closed = true
        loader.setAdReviewListener(null)
        loaded?.let(loader::destroy)
        loaded = null
        loader.destroy()
    }

    loader.placement = placement.placement
    loader.setCustomData(placement.customData)
    loader.setAdReviewListener(androidAdReviewIds)
    placement.networkExtras.forEach(loader::setExtraParameter)
    placement.localExtras.forEach { (key, value) -> loader.setLocalExtraParameter(key, value.toAndroidValue()) }
    loader.setNativeAdListener(object : MaxNativeAdListener() {
        override fun onNativeAdLoaded(view: MaxNativeAdView?, ad: MaxAd) = onAndroidMain {
            if (closed || loaded != null) {
                loader.destroy(ad)
            } else {
                loaded = ad
                val id = MaxAds.nextInstanceId()
                instanceId = id
                onEvent(MaxAdEvent.Loaded(placement.id, ad.toCommon().copy(instanceId = id)))
                onResult(AndroidNativeCreative(loader, ad, id, vendorExpired, ::close) {
                    onEvent(MaxAdEvent.DisplayFailed(placement.id, MaxAdError(MaxAdErrorKind.Display, "MAX could not bind the native view.")))
                })
            }
        }

        override fun onNativeAdLoadFailed(adUnitId: String, error: MaxError) = onAndroidMain {
            if (!closed && loaded == null) {
                onEvent(MaxAdEvent.LoadFailed(placement.id, error.toCommon(MaxAdErrorKind.Load)))
                close()
                onResult(null)
            }
        }

        override fun onNativeAdClicked(ad: MaxAd) = onAndroidMain {
            if (!closed) onEvent(MaxAdEvent.Clicked(placement.id, ad.toCommon().copy(instanceId = instanceId)))
        }

        override fun onNativeAdExpired(ad: MaxAd) = onAndroidMain {
            if (!closed) {
                vendorExpired.value = true
                onEvent(MaxAdEvent.Expired(placement.id))
                close()
            }
        }
    })
    loader.setRevenueListener { ad ->
        onAndroidMain {
            if (!closed && !impressionReported) {
                impressionReported = true
                val info = ad.toCommon().copy(instanceId = instanceId)
                onEvent(MaxAdEvent.Displayed(placement.id, info))
                maxRevenue(ad.revenue, ad.revenuePrecision)?.let {
                    onEvent(MaxAdEvent.Paid(placement.id, info, it))
                }
            }
        }
    }
    loader.loadAd()
    return ::close
}

private class AndroidNativeCreative(
    private val loader: MaxNativeAdLoader,
    private val ad: MaxAd,
    instanceId: Long,
    override val vendorExpired: StateFlow<Boolean>,
    private val release: () -> Unit,
    private val failed: () -> Unit,
) : MaxNativeCreative {
    private var renderView: MaxNativeAdView? = null
    override val isExpired: Boolean get() = ad.nativeAd?.isExpired != false
    override val info: MaxNativeInfo = ad.nativeAd.let {
        MaxNativeInfo(
            ad.toCommon().copy(instanceId = instanceId), it?.title, it?.advertiser, it?.body, it?.callToAction,
            it?.starRating, it?.mediaContentAspectRatio?.toDouble()?.takeIf { ratio -> ratio > 0 },
        )
    }

    override val layoutAssets = ad.nativeAd.let {
        nativeLayoutAssets(
            info,
            hasIcon = it?.icon != null || it?.iconView != null,
            hasMedia = it?.mediaView != null || it?.mainImage != null,
        )
    }

    fun render(context: Context, layout: MaxNativeAdLayout, widthDp: Double): MaxNativeAdView? {
        if (isExpired) return null
        val view = buildAndroidNativeLayout(context, layout, layoutAssets, widthDp) ?: return null
        return attach(view)
    }

    fun render(context: Context, layout: MaxNativeLayout): MaxNativeAdView? {
        if (ad.nativeAd?.isExpired != false) return null
        return attach(nativeView(context, layout))
    }

    private fun attach(view: MaxNativeAdView): MaxNativeAdView? {
        if (loader.render(view, ad)) {
            renderView = view
            return view
        }
        failed()
        return null
    }

    override fun close() {
        release()
        renderView?.visibility = View.GONE
        renderView = null
    }
}

private fun nativeView(context: Context, layout: MaxNativeLayout): MaxNativeAdView {
    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        setBackgroundColor(Color.WHITE)
    }
    fun label(size: Float, bold: Boolean = false) = TextView(context).apply {
        id = View.generateViewId()
        setTextColor(Color.BLACK)
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    val icon = ImageView(context).apply { id = View.generateViewId() }
    val title = label(16f, bold = true).apply { maxLines = 2 }
    val advertiser = label(12f)
    val body = label(14f).apply { maxLines = 2 }
    val options = FrameLayout(context).apply { id = View.generateViewId() }
    val media = FrameLayout(context).apply { id = View.generateViewId() }
    val cta = Button(context).apply { id = View.generateViewId() }
    val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(icon, LinearLayout.LayoutParams(context.dp(40), context.dp(40)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(8), 0, 0, 0)
            addView(label(11f).apply { text = "Ad" })
            addView(title)
            addView(advertiser)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(options, LinearLayout.LayoutParams(context.dp(32), context.dp(32)))
    }
    column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    column.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    if (layout == MaxNativeLayout.Card) column.addView(media, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(96)))
    column.addView(cta, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    val binder = MaxNativeAdViewBinder.Builder(column)
        .setTitleTextViewId(title.id)
        .setAdvertiserTextViewId(advertiser.id)
        .setBodyTextViewId(body.id)
        .setIconImageViewId(icon.id)
        .setOptionsContentViewGroupId(options.id)
        .setCallToActionButtonId(cta.id)
    if (layout == MaxNativeLayout.Card) binder.setMediaContentViewGroupId(media.id)
    return MaxNativeAdView(binder.build(), context)
}

private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun onAndroidMain(action: () -> Unit) {
    val main = Looper.getMainLooper()
    if (Looper.myLooper() == main) action() else Handler(main).post(action)
}
