package dev.garbage.max.cmp.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import dev.garbage.max.cmp.nativead.nativeLayoutMeasurements
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAds
import dev.garbage.max.cmp.MaxBannerConfiguration
import dev.garbage.max.cmp.MaxBannerControl
import dev.garbage.max.cmp.MaxBannerController
import dev.garbage.max.cmp.MaxNativeFeedWindow
import dev.garbage.max.cmp.MaxBannerRefresh
import dev.garbage.max.cmp.MaxBannerSize
import dev.garbage.max.cmp.MaxNativeLayout
import dev.garbage.max.cmp.MaxNativeLease
import dev.garbage.max.cmp.MaxNativePool
import dev.garbage.max.cmp.MaxNativePoolPolicy
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.MaxPlatformViewApi
import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import dev.garbage.max.cmp.nativead.measureNativeLayoutHeight
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Set [visible] to false for hidden placements. Change [refreshKey] to manually request a new ad. */
@Composable
public fun MaxBanner(
    placement: MaxPlacement,
    modifier: Modifier = Modifier,
    size: MaxBannerSize = MaxBannerSize.Standard,
    refresh: MaxBannerRefresh = MaxBannerRefresh.Automatic,
    visible: Boolean = true,
    refreshKey: Int = 0,
    onEvent: (MaxAdEvent) -> Unit = {},
) {
    MaxBannerContent(placement, modifier, MaxBannerConfiguration(size, refresh), visible, refreshKey, null, onEvent)
}

/** Starts a host-managed refresh timer while at least half of the banner is visible. */
@Composable
public fun MaxBanner(
    placement: MaxPlacement,
    refreshInterval: Duration,
    modifier: Modifier = Modifier,
    size: MaxBannerSize = MaxBannerSize.Standard,
    visible: Boolean = true,
    refreshKey: Int = 0,
    onEvent: (MaxAdEvent) -> Unit = {},
) {
    require(refreshInterval in 30.seconds..120.seconds)
    MaxBannerContent(placement, modifier, MaxBannerConfiguration(size, MaxBannerRefresh.Manual), visible, refreshKey, refreshInterval, onEvent)
}

/** Uses the supplied timeout and telemetry tag. Compose measures the available width. */
@Composable
public fun MaxBanner(
    placement: MaxPlacement,
    configuration: MaxBannerConfiguration,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    refreshKey: Int = 0,
    onEvent: (MaxAdEvent) -> Unit = {},
) {
    MaxBannerContent(placement, modifier, configuration, visible, refreshKey, null, onEvent)
}

@Composable
private fun MaxBannerContent(
    placement: MaxPlacement,
    modifier: Modifier,
    configuration: MaxBannerConfiguration,
    visible: Boolean,
    refreshKey: Int,
    refreshInterval: Duration?,
    onEvent: (MaxAdEvent) -> Unit,
) {
    val manager = rememberMaxAdManager()
    val renderer = LocalMaxAdRenderer.current
    val size = configuration.size
    val revision by LocalMaxAdSource.current.inventoryRevision.collectAsState()
    val canLoad = maxAdsAllowed()
    val active = adHostActive()
    val callback by rememberUpdatedState(onEvent)
    if (!canLoad) return

    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val availableWidth = if (constraints.hasBoundedWidth) floor(maxWidth.value).toInt() else 320
        val defaultWidth = when (size) {
            MaxBannerSize.Standard -> if (availableWidth >= 728) 728 else 320
            MaxBannerSize.MediumRectangle -> 300
            else -> availableWidth
        }
        if (availableWidth < defaultWidth || defaultWidth <= 0) return@BoxWithConstraints
        val initialHeight = when (size) {
            MaxBannerSize.Standard -> if (defaultWidth == 728) 90 else 50
            MaxBannerSize.MediumRectangle -> 250
            MaxBannerSize.AnchoredAdaptive -> 90
            is MaxBannerSize.InlineAdaptive -> size.maximumHeightDp
        }
        val config = configuration.copy(availableWidthDp = defaultWidth)
        key(manager, placement, config, revision) {
            val adaptive = size is MaxBannerSize.InlineAdaptive || size == MaxBannerSize.AnchoredAdaptive
            var measuredHeight by remember { mutableStateOf<Int?>(null) }
            val height = measuredHeight ?: initialHeight
            var inViewport by remember { mutableStateOf(false) }
            var timerTicks by remember { mutableStateOf(0) }
            val show = visible && active && inViewport
            LaunchedEffect(show, refreshInterval) {
                if (refreshInterval != null && show) {
                    while (true) {
                        delay(refreshInterval)
                        timerTicks++
                    }
                }
            }
            var controller by remember { mutableStateOf<MaxBannerControl?>(null) }
            LaunchedEffect(manager, placement, config) {
                val opened = manager.openBanner(placement, config) { event ->
                    if (event is MaxAdEvent.Loaded && adaptive) {
                        event.ad.height?.takeIf { it in 1..initialHeight }?.let { measuredHeight = it }
                    }
                    callback(event)
                }
                try {
                    controller = opened
                    awaitCancellation()
                } finally {
                    controller = null
                    withContext(NonCancellable) { opened.close() }
                }
            }
            // A constrained parent can shrink the slot. Compare against the actual
            // creative size, including adaptive height once MAX reports it.
            val density = LocalDensity.current
            val expectedWidth = with(density) { defaultWidth.dp.roundToPx().toDouble() }
            val expectedHeight = if (adaptive && measuredHeight == null) null else with(density) { height.dp.roundToPx() }
            val bannerModifier = Modifier.width(defaultWidth.dp).height(height.dp).onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                val expectedArea = expectedWidth * (expectedHeight ?: coordinates.size.height)
                inViewport = expectedArea > 0 && bounds.width.toDouble() * bounds.height >= expectedArea * 0.5
            }
            val opened = controller
            val refreshSignal = refreshKey to timerTicks
            var handledRefresh by remember(opened) { mutableStateOf(refreshSignal) }
            LaunchedEffect(opened, show, refreshSignal) {
                if (opened != null) {
                    opened.setVisible(show)
                    if (show && handledRefresh != refreshSignal) {
                        // If the ad leaves the viewport, keep this refresh queued for re-entry.
                        opened.enqueueRefresh()
                        handledRefresh = refreshSignal
                    } else if (show && opened !is MaxBannerController<*>) {
                        opened.load()
                    }
                }
            }
            // An offscreen timeout can remove the platform view. Keep measuring the slot
            // so re-entry can notify the controller and create its replacement.
            Box(bannerModifier) {
                if (opened != null) {
                    if (renderer != null) renderer.Banner(opened, Modifier.matchParentSize())
                    else PlatformBanner(opened, Modifier.matchParentSize())
                }
            }
        }
    }
}

/** Creates and disposes a single native placement, with a manually bound MAX native view. */
@Composable
public fun MaxNativeAd(
    placement: MaxPlacement,
    modifier: Modifier = Modifier,
    layout: MaxNativeLayout = MaxNativeLayout.Card,
    visible: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
) {
    val session = rememberMaxNativeFeed(placement, singleNativeWindow(visible), onEvent = onEvent)
    MaxNativeFeedSlot(session, singleNativeSlot, modifier, layout)
}

/** Renders a manual MAX native placement using a custom layout declared in common code. */
@Composable
public fun MaxNativeAd(
    placement: MaxPlacement,
    layout: MaxNativeAdLayout,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
) {
    val session = rememberMaxNativeFeed(placement, singleNativeWindow(visible), onEvent = onEvent)
    MaxNativeFeedSlot(session, singleNativeSlot, layout, modifier)
}

private const val singleNativeSlot = "ad"

private fun singleNativeWindow(visible: Boolean) =
    MaxNativeFeedWindow(if (visible) listOf(singleNativeSlot) else emptyList())

/** Renders one ad from a shared pool. Use stable keys for your Compose feed items. */
@Composable
public fun MaxNativeAd(
    pool: MaxNativePool,
    modifier: Modifier = Modifier,
    layout: MaxNativeLayout = MaxNativeLayout.Card,
    visible: Boolean = true,
) {
    NativeAdFromPool(pool, visible) { lease, display ->
        MaxNativeAd(lease, modifier, layout, display)
    }
}

/** Uses stable feed item keys and the same custom layout API as a single placement. */
@Composable
public fun MaxNativeAd(
    pool: MaxNativePool,
    layout: MaxNativeAdLayout,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    NativeAdFromPool(pool, visible) { lease, display ->
        MaxNativeAd(lease, layout, modifier, display)
    }
}

@OptIn(MaxPlatformViewApi::class)
@Composable
private fun NativeAdFromPool(
    pool: MaxNativePool,
    visible: Boolean,
    content: @Composable (MaxNativeLease, Boolean) -> Unit,
) {
    val canLoad = maxAdsAllowed()
    var lease by remember(pool) { mutableStateOf<MaxNativeLease?>(null) }
    val active = adHostActive()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val revision by MaxAds.adInventoryRevision.collectAsState()
    LaunchedEffect(pool, canLoad, visible, lifecycle, revision) {
        if (!canLoad || !visible) return@LaunchedEffect
        var initialDemand = true
        while (true) {
            val ad = awaitNativeLease(lifecycle.currentStateFlow, pool.readyCount, pool::take) {
                if (initialDemand) pool.preload(1)
            }
            initialDemand = false
            lease = ad
            try {
                ad.awaitVendorExpiration()
            } finally {
                if (lease === ad) lease = null
                ad.close()
            }
        }
    }
    if (canLoad) lease?.let { content(it, visible && active) }
}

// Another slot can take the last ad between the inventory signal and a resume.
// Request at most one refill, then wait for fresh inventory without polling.
internal suspend fun <T : Any> awaitNativeLease(
    lifecycle: StateFlow<Lifecycle.State>,
    readyCount: StateFlow<Int>,
    take: suspend () -> T?,
    onEmpty: suspend () -> Unit,
): T {
    var requested = false
    while (true) {
        lifecycle.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        take()?.let { return it }
        if (!requested) {
            requested = true
            onEmpty()
        }
        readyCount.first { it > 0 }
    }
}

/** Renders a lease obtained from [MaxNativePool.take]. This view owns that lease once attached. */
@Composable
public fun MaxNativeAd(
    lease: MaxNativeLease,
    modifier: Modifier = Modifier,
    layout: MaxNativeLayout = MaxNativeLayout.Card,
    visible: Boolean = true,
) {
    MaxNativeAd(lease, rememberNativeTemplate(layout), modifier, visible)
}

@Composable
internal fun rememberNativeTemplate(layout: MaxNativeLayout): MaxNativeAdLayout = remember(layout) {
    if (layout == MaxNativeLayout.Card) dev.garbage.max.cmp.nativead.MaxNativeTemplates.medium()
    else dev.garbage.max.cmp.nativead.MaxNativeTemplates.compact()
}

/**
 * Renders and owns a lease using [layout]. The layout is captured once per lease.
 * Provide a bounded width and enough height for the declared assets.
 */
@OptIn(MaxPlatformViewApi::class)
@Composable
public fun MaxNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeAdLayout,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val canLoad = maxAdsAllowed()
    val active = adHostActive()
    val revision by MaxAds.adInventoryRevision.collectAsState()
    if (!canLoad || !lease.isCurrent(revision)) return

    key(lease) {
        val originalLayout = remember { layout }
        var mounted by remember { mutableStateOf(false) }
        val nativeSize by lease.nativeLayoutMeasurements.collectAsState()
        val fontScale = LocalDensity.current.fontScale
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val width = if (constraints.hasBoundedWidth) maxWidth.value.toDouble() else 0.0
            val height = nativeSize?.takeIf { kotlin.math.abs(it.widthDp - width) < 0.5 }?.heightDp
                ?.let { ceil(it).dp } ?: remember(originalLayout, lease, width, fontScale) {
                    lease.measureNativeLayoutHeight(originalLayout, width)?.let { ceil(it).dp }
                }
            val fits = height != null && (!constraints.hasBoundedHeight || height <= maxHeight)
            if (fits || mounted) {
                if (!mounted) SideEffect { mounted = true }
                PlatformNativeAd(
                    lease,
                    originalLayout,
                    width,
                    Modifier.fillMaxWidth().height(if (fits) checkNotNull(height) else 0.dp),
                    visible && active && fits,
                )
            }
        }
    }
}

/** Prefetches while the host is active and clears the cache on disposal. */
@Composable
public fun rememberMaxNativePool(
    placement: MaxPlacement,
    preloadCount: Int = 3,
    enabled: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativePool {
    return rememberMaxNativePool(placement, MaxNativePoolPolicy(capacity = preloadCount), enabled = enabled, onEvent = onEvent)
}

/** Pass a stable viewport snapshot to refill the pool when visible feed items change. */
@Composable
public fun rememberMaxNativePool(
    placement: MaxPlacement,
    policy: MaxNativePoolPolicy,
    viewportKey: Any? = null,
    enabled: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativePool {
    val callback by rememberUpdatedState(onEvent)
    val pool = remember(placement, policy) { MaxNativePool(placement, policy) { callback(it) } }
    val allowed = maxAdsAllowed()
    val active = adHostActive()
    val revision by MaxAds.adInventoryRevision.collectAsState()
    LaunchedEffect(pool, viewportKey, enabled, allowed, active, revision) {
        if (!allowed) pool.clear() else if (enabled && active) pool.preload()
    }
    CloseOnDispose(pool)
    return pool
}

@Composable
private fun CloseOnDispose(pool: MaxNativePool) {
    LaunchedEffect(pool) {
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { pool.close() }
        }
    }
}

@Composable
private fun adHostActive(): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    return state.isAtLeast(Lifecycle.State.RESUMED)
}

@Composable
internal expect fun PlatformBanner(controller: MaxBannerControl, modifier: Modifier)

@Composable
internal expect fun PlatformNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeLayout,
    modifier: Modifier,
    visible: Boolean,
)

@Composable
internal expect fun PlatformNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeAdLayout,
    widthDp: Double,
    modifier: Modifier,
    visible: Boolean,
)
