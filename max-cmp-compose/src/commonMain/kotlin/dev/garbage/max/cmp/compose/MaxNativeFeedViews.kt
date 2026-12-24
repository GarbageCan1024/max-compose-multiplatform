package dev.garbage.max.cmp.compose

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAdError
import dev.garbage.max.cmp.MaxAdErrorKind
import dev.garbage.max.cmp.MaxNativeFeedControls
import dev.garbage.max.cmp.MaxNativeFeedBinding
import dev.garbage.max.cmp.MaxNativeFeedManager
import dev.garbage.max.cmp.MaxNativeFeedSession
import dev.garbage.max.cmp.MaxNativeFeedControl
import dev.garbage.max.cmp.MaxNativeFeedHost
import dev.garbage.max.cmp.MaxNativeFeedCapacityException
import dev.garbage.max.cmp.MaxNativeFeedWindow
import dev.garbage.max.cmp.MaxNativeLayout
import dev.garbage.max.cmp.MaxNativeLease
import dev.garbage.max.cmp.MaxNativePoolPolicy
import dev.garbage.max.cmp.MaxNativeRetentionPolicy
import dev.garbage.max.cmp.MaxNativeSlotState
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.MaxPlatformViewApi
import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import dev.garbage.max.cmp.nativead.measureNativeLayoutHeight
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.ceil
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Converts LazyColumn or LazyRow geometry into visible and lookahead ad slots.
 * Budgets count neighboring ad slots, skipping content items. Map item indices to stable slot IDs.
 * Replace the map when items move. A transient unmeasured frame keeps the last window.
 * The default window retains one ad slot behind the current scroll direction.
 */
@Composable
public fun rememberMaxNativeFeedWindow(
    listState: LazyListState,
    adSlotsByIndex: Map<Int, String>,
    prefetchItems: Int = 1,
): MaxNativeFeedWindow = rememberMaxNativeFeedWindow(listState, adSlotsByIndex, prefetchItems, retainItems = 1)

/**
 * Tracks up to [prefetchItems] ad slots ahead and [retainItems] behind the viewport.
 * Both counts must be nonnegative. Use [placements] to override the feed placement by slot ID.
 * An empty list clears demand for all slots.
 */
@Composable
public fun rememberMaxNativeFeedWindow(
    listState: LazyListState,
    adSlotsByIndex: Map<Int, String>,
    prefetchItems: Int,
    retainItems: Int,
    placements: Map<String, MaxPlacement> = emptyMap(),
): MaxNativeFeedWindow {
    require(prefetchItems >= 0 && retainItems >= 0)
    val window by produceState(
        MaxNativeFeedWindow(emptyList()), listState, adSlotsByIndex, prefetchItems, retainItems, placements,
    ) {
        snapshotFlow {
            val info = listState.layoutInfo
            nativeFeedWindowForViewport(
                visibleIndices = info.visibleItemsInfo.filter { item ->
                    item.offset < info.viewportEndOffset && item.offset.toLong() + item.size > info.viewportStartOffset
                }.map { it.index },
                itemCount = info.totalItemsCount,
                slots = adSlotsByIndex,
                forward = !listState.lastScrolledBackward,
                prefetchItems = prefetchItems,
                retainItems = retainItems,
                placements = placements,
            )
        }.filterNotNull().collect { value = it }
    }
    return window
}

/** Null means a transient unmeasured viewport; an empty dataset explicitly clears demand. */
internal fun nativeFeedWindowForViewport(
    visibleIndices: List<Int>,
    itemCount: Int,
    slots: Map<Int, String>,
    forward: Boolean,
    prefetchItems: Int = 1,
    retainItems: Int = 1,
    placements: Map<String, MaxPlacement> = emptyMap(),
): MaxNativeFeedWindow? {
    require(prefetchItems >= 0 && retainItems >= 0)
    if (itemCount <= 0) return MaxNativeFeedWindow(emptyList())
    if (visibleIndices.isEmpty()) return null
    val lower = visibleIndices.min().coerceIn(0, itemCount - 1)
    val upper = visibleIndices.max().coerceIn(0, itemCount - 1)
    val seen = mutableSetOf<String>()
    val visible = visibleIndices.filter { it in 0 until itemCount }.mapNotNull(slots::get).filter(seen::add)
    val before = slots.entries.filter { it.key in 0 until lower }.sortedByDescending { it.key }
    val after = slots.entries.filter { it.key > upper && it.key < itemCount }.sortedBy { it.key }
    fun take(entries: List<Map.Entry<Int, String>>, count: Int): List<String> =
        entries.asSequence().map { it.value }.filter { it !in seen }.distinct().take(count).onEach(seen::add).toList()
    val ahead = take(if (forward) after else before, prefetchItems)
    val behind = take(if (forward) before else after, retainItems)
    return MaxNativeFeedWindow(visible, ahead, behind, placements)
}

/**
 * Opens a screen-owned feed through the current ad manager. Pass the nullable result directly
 * to [MaxNativeFeedSlot] while the session is opening or waiting for permission or capacity.
 * Set [enabled] to false for a hidden screen. Leaving composition closes the session.
 */
@Composable
public fun rememberMaxNativeFeed(
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedControl? =
    rememberNativeFeed(null, placement, window, MaxNativeRetentionPolicy(), policy, enabled, null, onEvent)

/** Applies [retention] while the screen-owned feed is disabled or its host is paused. */
@Composable
public fun rememberMaxNativeFeed(
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    retention: MaxNativeRetentionPolicy,
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedControl? = rememberNativeFeed(null, placement, window, retention, policy, enabled, null, onEvent)

/** Opens a screen-owned feed sharing the inventory and request limits of [manager]. */
@Composable
public fun rememberMaxNativeFeed(
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    manager: MaxNativeFeedManager,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedSession? =
    rememberMaxNativeFeed(placement, window, MaxNativeRetentionPolicy(), policy, enabled, manager, onEvent)

/** Opens a feed with explicit [retention] and closes its session on disposal. Share [manager] across screens. */
@Composable
public fun rememberMaxNativeFeed(
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    retention: MaxNativeRetentionPolicy,
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    manager: MaxNativeFeedManager,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedSession? =
    rememberNativeFeed(null, placement, window, retention, policy, enabled, manager, onEvent) as? MaxNativeFeedSession

/**
 * Reattaches a returning screen to a manager-owned feed. Give concurrent screens distinct
 * [sessionKey] values. Detach the previous host before changing the placement or policy.
 * Leaving composition detaches the host. Call the manager's `closeSession(sessionKey)`
 * when permanently removing the screen.
 */
@Composable
public fun rememberMaxNativeFeed(
    sessionKey: String,
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedControl? = rememberNativeFeed(sessionKey, placement, window, retention, policy, enabled, null, onEvent)

/** Attaches to [manager]'s keyed session. Call its `closeSession(sessionKey)` when the screen is retired. */
@Composable
public fun rememberMaxNativeFeed(
    sessionKey: String,
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    manager: MaxNativeFeedManager,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedSession? =
    rememberNativeFeed(sessionKey, placement, window, retention, policy, enabled, manager, onEvent) as? MaxNativeFeedSession

/**
 * Opens a feed with an injected [manager]. A non-null [sessionKey] requires revocable host
 * bindings. Omit the key to close the session when the composable leaves the screen.
 */
@Composable
public fun rememberMaxNativeFeed(
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    manager: MaxNativeFeedControls,
    sessionKey: String? = null,
    retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
    policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
    enabled: Boolean = true,
    onEvent: (MaxAdEvent) -> Unit = {},
): MaxNativeFeedControl? = rememberNativeFeed(sessionKey, placement, window, retention, policy, enabled, manager, onEvent)

@OptIn(MaxPlatformViewApi::class)
@Composable
private fun rememberNativeFeed(
    sessionKey: String?,
    placement: MaxPlacement,
    window: MaxNativeFeedWindow,
    retention: MaxNativeRetentionPolicy,
    policy: MaxNativePoolPolicy,
    enabled: Boolean,
    manager: MaxNativeFeedControls?,
    onEvent: (MaxAdEvent) -> Unit,
): MaxNativeFeedControl? {
    val adManager = rememberMaxAdManager()
    val callback by rememberUpdatedState(onEvent)
    var feed by remember(manager, adManager, sessionKey, placement, policy, retention) {
        mutableStateOf<MaxNativeFeedControl?>(null)
    }
    var binding by remember(manager, adManager, sessionKey, placement, policy, retention) {
        mutableStateOf<MaxNativeFeedHost?>(null)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val canLoad = maxAdsAllowed()
    val isEnabled by rememberUpdatedState(enabled && canLoad)
    val currentWindow by rememberUpdatedState(window)
    LaunchedEffect(manager, adManager, sessionKey, placement, policy, retention, lifecycle, canLoad) {
        if (!canLoad) return@LaunchedEffect
        var previous: MaxNativeFeedBinding? = null
        while (lifecycle.currentState != Lifecycle.State.DESTROYED) {
            val recovery = previous
            if (recovery != null) {
                // Evicted inactive screens must not evict each other in a background loop.
                val resumed = snapshotFlow { isEnabled }.combine(lifecycle.currentStateFlow) { enabled, state ->
                    when {
                        state == Lifecycle.State.DESTROYED -> false
                        enabled && state.isAtLeast(Lifecycle.State.RESUMED) -> true
                        else -> null
                    }
                }.filterNotNull().first()
                if (!resumed) return@LaunchedEffect
            }
            val session = try {
                when {
                    recovery != null -> recovery.reopenAfterEviction { callback(it) }
                    manager == null -> adManager.openNativeFeedControl(placement, policy, retention, sessionKey) { callback(it) }
                    sessionKey == null -> manager.open(placement, policy, retention, onEvent = { callback(it) })
                    else -> manager.session(sessionKey, placement, policy, retention, onEvent = { callback(it) })
                }
            } catch (_: MaxNativeFeedCapacityException) {
                callback(MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Busy, "Native feed session limit reached.")))
                if (manager != null) manager.awaitCapacity() else adManager.awaitNativeFeedCapacity()
                continue
            } catch (invalid: IllegalArgumentException) {
                callback(MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Configuration,
                    invalid.message ?: "Invalid Native feed configuration.")))
                return@LaunchedEffect
            } ?: return@LaunchedEffect
            var attached: MaxNativeFeedHost? = null
            try {
                attached = session.attachHost()
                if (sessionKey != null && attached == null) {
                    callback(MaxAdEvent.LoadFailed(placement.id, MaxAdError(MaxAdErrorKind.Unsupported, "Keyed Native feeds require revocable host bindings.")))
                    return@LaunchedEffect
                }
                val active = isEnabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                if (attached != null) {
                    attached.setActive(active)
                    attached.updateWindow(currentWindow)
                } else {
                    session.setActive(active)
                    session.updateWindow(currentWindow)
                }
                binding = attached
                feed = session
                if (attached == null) {
                    lifecycle.currentStateFlow.first { it == Lifecycle.State.DESTROYED }
                    return@LaunchedEffect
                }
                attached.isCurrent.combine(lifecycle.currentStateFlow) { current, state ->
                    !current || state == Lifecycle.State.DESTROYED
                }.first { it }
                previous = attached as? MaxNativeFeedBinding ?: return@LaunchedEffect
            } finally {
                feed = null
                binding = null
                withContext(NonCancellable) {
                    if (sessionKey == null) session.close()
                    else if (attached != null) {
                        if (lifecycle.currentState == Lifecycle.State.DESTROYED) {
                            // A retained platform view can hold the destroyed Activity.
                            attached.updateWindow(MaxNativeFeedWindow(emptyList()))
                        }
                        attached.close()
                    }
                }
            }
        }
    }
    val currentBinding = binding
    val owned = currentBinding?.isCurrent?.collectAsState()?.value ?: true
    val currentFeed = feed?.takeIf { owned }
    LaunchedEffect(currentFeed, currentBinding, lifecycle, enabled, canLoad) {
        val session = currentFeed ?: return@LaunchedEffect
        lifecycle.currentStateFlow.collect {
            val active = enabled && canLoad && it.isAtLeast(Lifecycle.State.RESUMED)
            if (currentBinding != null) currentBinding.setActive(active) else session.setActive(active)
        }
    }
    LaunchedEffect(currentFeed, currentBinding, window) {
        if (currentFeed != null) {
            if (currentBinding != null) currentBinding.updateWindow(window) else currentFeed.updateWindow(window)
        }
    }
    return currentFeed
}

/**
 * Renders the slot identified by [slotId] in the session window. Use the same ID as the list
 * item key. Reserve space in [placeholder] so the slot can enter the viewport before ad load.
 */
@Composable
public fun MaxNativeFeedSlot(
    session: MaxNativeFeedControl?,
    slotId: String,
    modifier: Modifier = Modifier,
    layout: MaxNativeLayout = MaxNativeLayout.Card,
    placeholder: @Composable () -> Unit = {},
) {
    MaxNativeFeedSlot(session, slotId, rememberNativeTemplate(layout), modifier, placeholder)
}

/**
 * Shows [placeholder] until the default renderer can fit [layout] at a bounded width and
 * reserve a creative. The slot releases the lease back to [session] on disposal.
 * Only MAX callbacks establish an impression, even after the native view is mounted.
 */
@OptIn(MaxPlatformViewApi::class)
@Composable
public fun MaxNativeFeedSlot(
    session: MaxNativeFeedControl?,
    slotId: String,
    layout: MaxNativeAdLayout,
    modifier: Modifier = Modifier,
    placeholder: @Composable () -> Unit = {},
) {
    val renderer = LocalMaxAdRenderer.current
    if (renderer != null && session != null && maxAdsAllowed()) {
        renderer.NativeSlot(session, slotId, modifier)
        return
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = if (constraints.hasBoundedWidth) maxWidth.value.toDouble() else 0.0
        val heightLimit = maxHeight.takeIf { constraints.hasBoundedHeight }
        FeedSlot(session, slotId, placeholder, canRender = { lease ->
            val measured = lease.measureNativeLayoutHeight(layout, width)
            measured != null && (heightLimit == null || ceil(measured).dp <= heightLimit)
        }) { MaxNativeAd(it, layout) }
    }
}

@OptIn(MaxPlatformViewApi::class)
@Composable
private fun FeedSlot(
    session: MaxNativeFeedControl?,
    slotId: String,
    placeholder: @Composable () -> Unit,
    canRender: (MaxNativeLease) -> Boolean,
    content: @Composable (MaxNativeLease) -> Unit,
) {
    val renderCheck by rememberUpdatedState(canRender)
    val allowed = maxAdsAllowed()
    val slotState = session?.state?.collectAsState()?.value?.get(slotId)
    var lease by remember(session, slotId) { mutableStateOf<MaxNativeLease?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session, slotId, allowed, lifecycle) {
        if (session == null || !allowed) return@LaunchedEffect
        session.state.map {
            when (val slot = it[slotId]) {
                is MaxNativeSlotState.Ready -> slot.info
                is MaxNativeSlotState.Reserved -> slot.info
                is MaxNativeSlotState.Mounted -> slot.info
                else -> null
            }
        }.distinctUntilChanged().collectLatest { info ->
            if (info != null) {
                while (true) {
                    val reserved = snapshotFlow { renderCheck }
                        .combine(session.state) { check, slots -> check.takeIf { slots[slotId] is MaxNativeSlotState.Ready } }
                        .filterNotNull()
                        .map { session.mount(slotId, it) }
                        .filterNotNull()
                        .first()
                    lease = reserved
                    try {
                        reserved.observeHostDestruction {
                            lifecycle.currentStateFlow.first { it == Lifecycle.State.DESTROYED }
                        }
                        // An unbound reservation may become invalid before the platform factory runs.
                        snapshotFlow { renderCheck }
                            .combine(session.state) { check, slots ->
                                slots[slotId] is MaxNativeSlotState.Reserved && !check(reserved)
                            }.first { it }
                    } finally {
                        lease = null
                        withContext(NonCancellable) { session.release(slotId, reserved) }
                    }
                }
            }
        }
    }
    val creative = lease
    if (allowed && creative != null && (slotState is MaxNativeSlotState.Mounted || canRender(creative))) {
        content(creative)
    } else {
        placeholder()
    }
}
