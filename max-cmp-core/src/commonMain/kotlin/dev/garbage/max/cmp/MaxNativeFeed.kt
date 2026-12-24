package dev.garbage.max.cmp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Demand for one feed. Use stable, nonblank slot IDs, unique across all three lists.
 *
 * @property visible Slots eligible to mount. These take priority over speculative loads.
 * @property prefetch Slots to load ahead, nearest first.
 * @property retained Slots to keep if already loaded. These do not initiate new loads.
 * @property placements Per-slot overrides of the session's default placement.
 */
public data class MaxNativeFeedWindow(
    public val visible: List<String>,
    public val prefetch: List<String> = emptyList(),
    public val retained: List<String> = emptyList(),
    public val placements: Map<String, MaxPlacement> = emptyMap(),
) {
    init {
        val ids = visible + prefetch + retained
        require(ids.all { it.isNotBlank() })
        require(ids.distinct().size == ids.size)
        require(placements.keys.all { it.isNotBlank() })
    }
}

/**
 * State of a single feed slot. A ready ad can be reserved by one renderer. The platform
 * confirms attachment before the slot becomes mounted. Use MAX ad events for impressions.
 */
public sealed interface MaxNativeSlotState {
    public data object Waiting : MaxNativeSlotState
    public data object Loading : MaxNativeSlotState
    public data class Retained(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data class Prefetched(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data class Ready(public val info: MaxNativeInfo) : MaxNativeSlotState
    /** A renderer owns the reservation while native binding is pending. */
    public data class Reserved(public val info: MaxNativeInfo) : MaxNativeSlotState
    /** The platform confirmed attachment for a visible slot. */
    public data class Mounted(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data object Consumed : MaxNativeSlotState
    public data class Failed(public val error: MaxAdError?) : MaxNativeSlotState
}

/** Manager-wide inventory. [sessions] includes inactive sessions and excludes parked handles. */
public data class MaxNativeFeedInventoryState(
    public val sessions: Int,
    public val readyOrMounted: Int,
    public val loading: Int,
    public val inactiveSessions: Int = 0,
    public val parkedSessions: Int = 0,
)

/** Moderate limits speculative loads. Critical pauses scheduling and trims all but visible mounted ads. */
public enum class MaxNativeMemoryPressure { Normal, Moderate, Critical }

/**
 * [inactiveAds] caps the ads kept while a feed is paused and must fit the session's capacity.
 * [retainMountedAds] permits the same slot to reattach its native view with a matching layout
 * and compatible host. A destroyed host or memory pressure may force earlier release.
 */
public data class MaxNativeRetentionPolicy(
    public val inactiveAds: Int = 1,
    public val retainMountedAds: Boolean = true,
) {
    init { require(inactiveAds >= 0) }
}

/**
 * Bounds speculative loads, inactive sessions and reuse within one feed manager.
 *
 * [speculativeAds] limits occupied capacity when starting prefetches. Leave it null for the
 * manager's default. Inactive sessions can be parked when [maxInactiveSessions] is exceeded,
 * [inactiveTtl] expires or a new session needs capacity. A parked handle holds no inventory.
 * [reusableAds], [reusableAdsPerPlacement] and [reuseLifetime] cap the optional reuse cache.
 */
public data class MaxNativeFeedLimits(
    public val speculativeAds: Int? = null,
    public val maxInactiveSessions: Int = 32,
    public val maxSessions: Int = 64,
    public val inactiveTtl: Duration = 30.minutes,
    public val reusableAds: Int = Int.MAX_VALUE,
    public val reuseLifetime: Duration = Duration.INFINITE,
    public val reusableAdsPerPlacement: Int = 2,
) {
    init {
        require(speculativeAds == null || speculativeAds >= 0)
        require(maxSessions > 0 && maxInactiveSessions in 0..maxSessions)
        require(reusableAds >= 0 && reusableAdsPerPlacement >= 0)
        require(inactiveTtl.isFinite() && !inactiveTtl.isNegative())
        require(!reuseLifetime.isNegative())
    }
}

/** Inactive feeds can retain inventory. Parked feeds need capacity to resume. Closed feeds cannot reopen. */
public enum class MaxNativeFeedStatus { Active, Inactive, Parked, Closed }

/** All session slots are occupied by active feeds. Wait for [MaxNativeFeedControls.awaitCapacity] before retrying. */
public class MaxNativeFeedCapacityException internal constructor() :
    IllegalStateException("The native feed manager has reached its session limit.")

/** Injectable process-wide Native inventory, session lifecycle and memory controls. */
public interface MaxNativeFeedControls {
    public val maximumAds: Int
    public val maximumConcurrentLoads: Int
    public val limits: MaxNativeFeedLimits
    public val state: StateFlow<MaxNativeFeedInventoryState>
    public val memoryPressure: StateFlow<MaxNativeMemoryPressure>
    public val reuseUnshownAds: StateFlow<Boolean>
    /** Enables sharing eligible unshown ads across matching placements and policies. Disabled by default. */
    public suspend fun setReuseUnshownAds(enabled: Boolean)

    /** Suspends until a session slot is available or reclaimable. Other callers can still acquire it first. */
    public suspend fun awaitCapacity()

    /** Opens an independent session. The caller must close it when the screen ends. */
    public suspend fun open(
        placement: MaxPlacement, policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        reuseUnshownAds: Boolean = true, onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl
    /** Opens a session with explicit [retention]. Reuse requires both [reuseUnshownAds] and manager opt-in. */
    public suspend fun open(
        placement: MaxPlacement, policy: MaxNativePoolPolicy, retention: MaxNativeRetentionPolicy,
        reuseUnshownAds: Boolean = true, onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl
    /**
     * Opens or retrieves a manager-owned session by nonblank [key]. Use a distinct key per
     * concurrent screen. Detach the previous host before changing the placement or policy.
     * Call [closeSession] when the screen will no longer return.
     */
    public suspend fun session(
        key: String, placement: MaxPlacement, policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
        reuseUnshownAds: Boolean = true, onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl
    /** Permanently removes a keyed session if present. */
    public suspend fun closeSession(key: String)

    /** Releases current inventory while keeping session handles available for future window updates. */
    public suspend fun clear()

    /** Reports host memory pressure. Restore [MaxNativeMemoryPressure.Normal] when the host recovers. */
    public suspend fun setMemoryPressure(value: MaxNativeMemoryPressure)
}

/**
 * Shares inventory across feeds. Use one manager across screens to enforce a common budget.
 * [maximumAds] includes in-flight requests. [maximumConcurrentLoads] must be between one and
 * [maximumAds]. Each session also observes its own [MaxNativePoolPolicy.capacity].
 *
 * Opening a session can throw [MaxNativeFeedCapacityException] when all sessions are active.
 * A session that no longer needs inventory should be paused or closed.
 */
public class MaxNativeFeedManager internal constructor(
    override val maximumAds: Int,
    override val maximumConcurrentLoads: Int,
    internal val dispatcher: CoroutineDispatcher,
    internal val scope: CoroutineScope,
    internal val adPermission: StateFlow<Boolean>,
    internal val inventoryRevision: StateFlow<Long>,
    override val limits: MaxNativeFeedLimits = MaxNativeFeedLimits(),
    private val changingInventory: () -> Boolean = { false },
    private val inventory: (MaxPlacement, MaxNativePoolPolicy, (MaxAdEvent) -> Unit) -> NativeFeedInventory,
) : MaxNativeFeedControls {
    public constructor(maximumAds: Int = 6, maximumConcurrentLoads: Int = 2) :
        this(maximumAds, maximumConcurrentLoads, MaxNativeFeedLimits())

    public constructor(maximumAds: Int, maximumConcurrentLoads: Int, limits: MaxNativeFeedLimits) : this(
        maximumAds, maximumConcurrentLoads, Dispatchers.Main.immediate,
        CoroutineScope(SupervisorJob() + Dispatchers.Main), MaxAds.canRequestAds, MaxAds.adInventoryRevision,
        limits, { MaxAds.inventoryChanging }, ::PoolFeedInventory,
    )

    init {
        require(maximumAds > 0 && maximumConcurrentLoads in 1..maximumAds)
    }

    internal val allowed: Boolean get() = nativeInventoryAllowed(adPermission, changingInventory())
    private val sessions = linkedSetOf<MaxNativeFeedSession>()
    private val parked = linkedSetOf<MaxNativeFeedSession>()
    private val keyed = linkedMapOf<String, KeyedSession>()
    private val inactive = linkedMapOf<MaxNativeFeedSession, Job>()
    private val reusable = ArrayDeque<ReusableAd>()
    private class ReusableAd(val placement: MaxPlacement, val policy: MaxNativePoolPolicy, val lease: MaxNativeLease) {
        var expiry: Job? = null
    }
    private val reuseState = MutableStateFlow(false)
    override val reuseUnshownAds: StateFlow<Boolean> = reuseState.asStateFlow()
    private class Abandoned(val owner: Any, val cancel: () -> Unit, var guard: Job? = null)
    private val abandoned = linkedMapOf<Any, Abandoned>()

    override suspend fun setReuseUnshownAds(enabled: Boolean): Unit = withContext(dispatcher) {
        reuseState.value = enabled
        if (!enabled) {
            cancelAbandoned()
            while (evictReusable()) { /* Disabling reuse releases every cached creative. */ }
        }
        schedule()
    }

    internal fun retainLate(owner: Any, token: Any, cancel: () -> Unit) {
        val revision = inventoryRevision.value
        val record = Abandoned(owner, cancel)
        abandoned[token] = record
        record.guard = scope.launch(dispatcher) {
            combine(adPermission, inventoryRevision, pressure, reuseState) { allowed, current, pressure, reuse ->
                !allowed || current != revision || pressure != MaxNativeMemoryPressure.Normal || !reuse
            }.first { it }
            record.cancel()
        }
    }

    internal fun finishLate(token: Any) { abandoned.remove(token)?.guard?.cancel() }

    internal fun cancelAbandoned(owner: Any? = null) {
        abandoned.values.toList().filter { owner == null || it.owner === owner }.forEach { it.cancel() }
    }

    internal fun cacheLate(placement: MaxPlacement, policy: MaxNativePoolPolicy, lease: MaxNativeLease): Boolean =
        occupied <= speculationBudget && reusable.size < limits.reusableAds &&
            reusable.count { it.placement == placement } < limits.reusableAdsPerPlacement && cache(placement, policy, lease)

    private var loading = 0
    private var occupied = 0
    private var scheduling = false
    private val pressure = MutableStateFlow(MaxNativeMemoryPressure.Normal)
    private var hostPressure = MaxNativeMemoryPressure.Normal
    private var systemPressure = MaxNativeMemoryPressure.Normal
    override val memoryPressure: StateFlow<MaxNativeMemoryPressure> = pressure.asStateFlow()
    private val speculationBudget: Int get() {
        val normal = (limits.speculativeAds ?: maxOf(1, maximumAds * 2 / 3)).coerceAtMost(maximumAds)
        return if (pressure.value == MaxNativeMemoryPressure.Moderate) minOf(normal, maximumAds / 2) else normal
    }
    private val snapshot = MutableStateFlow(MaxNativeFeedInventoryState(0, 0, 0))
    override val state: StateFlow<MaxNativeFeedInventoryState> = snapshot.asStateFlow()

    private fun publish() {
        snapshot.value = MaxNativeFeedInventoryState(sessions.size, occupied - loading, loading, inactive.size, parked.size)
    }

    override suspend fun awaitCapacity(): Unit = withContext(dispatcher) {
        state.first { it.sessions < limits.maxSessions || inactive.isNotEmpty() }
    }

    override suspend fun open(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        reuseUnshownAds: Boolean,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession = open(placement, policy, MaxNativeRetentionPolicy(), reuseUnshownAds, onEvent)

    override suspend fun open(
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        retention: MaxNativeRetentionPolicy,
        reuseUnshownAds: Boolean,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession {
        require(retention.inactiveAds <= policy.capacity)
        val taggedPolicy = policy.withContextTag()
        var opened: MaxNativeFeedSession? = null
        try {
            return withContext(dispatcher) {
                while (sessions.size >= limits.maxSessions) {
                    val oldest = inactive.keys.firstOrNull() ?: throw MaxNativeFeedCapacityException()
                    park(oldest)
                }
                // Late inventory may outlive the screen, but its callback must not.
                val delivery = SessionDelivery(onEvent)
                val emit: (MaxAdEvent) -> Unit = { delivery.onEvent?.invoke(it) }
                MaxNativeFeedSession(
                    this@MaxNativeFeedManager, placement.feedSnapshot(), taggedPolicy, retention, reuseUnshownAds,
                    emit, { delivery.onEvent = null },
                ) { inventory(it, taggedPolicy, emit) }.also {
                        opened = it
                        sessions.add(it)
                        publish()
                    }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { opened?.close() }
            throw cancelled
        }
    }

    /**
     * Reuses a matching session and updates its event listener. A different configuration
     * replaces a detached inactive or parked session. A conflicting live owner causes
     * [IllegalArgumentException].
     */
    override suspend fun session(
        key: String,
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        retention: MaxNativeRetentionPolicy,
        reuseUnshownAds: Boolean,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession {
        require(key.isNotBlank())
        require(retention.inactiveAds <= policy.capacity)
        val snapshot = placement.feedSnapshot()
        val taggedPolicy = policy.withContextTag()
        val delivery = SessionDelivery(onEvent)
        try {
            val session = withContext(dispatcher) {
                val previous = keyed[key]
                if (previous != null &&
                    (previous.placement != snapshot || !previous.policy.sameInventoryPolicy(taggedPolicy) ||
                        previous.retention != retention || previous.reuseUnshownAds != reuseUnshownAds)
                ) {
                    require(previous.session.canReplace) {
                        "This Native feed key is still in use with a different configuration. Close its host or use another key."
                    }
                    previous.session.close()
                }
                val entry = keyed[key] ?: run {
                    val callbacks = SessionCallbacks()
                    val created = open(snapshot, taggedPolicy, retention, reuseUnshownAds, callbacks::emit)
                    KeyedSession(created, snapshot, taggedPolicy, retention, reuseUnshownAds, callbacks)
                        .also { keyed[key] = it }
                }
                delivery.previous = entry.callbacks.latest
                entry.callbacks.latest = delivery
                entry.session
            }
            // Only a successful handoff supersedes all older listeners.
            delivery.previous = null
            return session
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + dispatcher) {
                delivery.cancelled = true
                val entry = keyed[key] ?: return@withContext
                if (entry.callbacks.latest !== delivery) return@withContext
                var fallback = delivery.previous
                while (fallback?.cancelled == true) fallback = fallback.previous
                entry.callbacks.latest = fallback
                if (fallback == null) entry.session.close()
            }
            throw cancelled
        }
    }

    internal suspend fun onActivityChanged(session: MaxNativeFeedSession, active: Boolean) {
        inactive.remove(session)?.cancel()
        if (session !in sessions) return
        if (!active) {
            if (limits.inactiveTtl == Duration.ZERO) {
                park(session)
                return
            }
            inactive[session] = scope.launch(dispatcher) {
                delay(limits.inactiveTtl)
                inactive.remove(session)
                park(session)
            }
            while (inactive.size > limits.maxInactiveSessions) {
                park(inactive.keys.first())
            }
        }
        publish()
    }

    private suspend fun park(session: MaxNativeFeedSession) {
        inactive.remove(session)?.cancel()
        if (!sessions.remove(session)) return
        parked.add(session)
        session.park()
        // The capacity observer may not run until after this call. Give an already
        // active waiter the vacant place before trimming the oldest parked handle.
        if (sessions.size < limits.maxSessions) {
            parked.firstOrNull { it.awaitingResume }?.setActive(true)
        }
        while (parked.size > limits.maxSessions) {
            val evicted = parked.first()
            val key = keyed.entries.firstOrNull { it.value.session === evicted }?.key
            evicted.evict(key)
        }
        publish()
        schedule()
    }

    internal suspend fun resume(session: MaxNativeFeedSession): Boolean {
        if (session in sessions) return true
        if (session !in parked) return false
        val displaced = if (sessions.size >= limits.maxSessions) {
            inactive.keys.firstOrNull() ?: return false
        } else null
        // Reserve the returning handle before parking its replacement. Trimming the
        // parked registry must never close the handle we are about to resume.
        parked.remove(session)
        sessions.add(session)
        if (displaced != null) park(displaced)
        publish()
        return session in sessions
    }

    override suspend fun closeSession(key: String): Unit = dispatcher.nativeCleanup {
        keyed[key]?.session?.close()
    }

    internal fun hasSession(key: String): Boolean = key in keyed

    /** Releases current inventory and keeps session handles. The next window update can refill them. */
    override suspend fun clear(): Unit = dispatcher.nativeCleanup {
        cancelAbandoned()
        sessions.toList().forEach { it.clearInventory() }
        while (evictReusable()) { /* Drain reusable creatives. */ }
    }

    internal fun currentDelivery(session: MaxNativeFeedSession): Any? =
        keyed.values.firstOrNull { it.session === session }?.callbacks?.latest

    internal fun pendingDeliveryCleanup(session: MaxNativeFeedSession): (() -> Unit)? {
        val callbacks = keyed.values.firstOrNull { it.session === session }?.callbacks ?: return null
        val pending = callbacks.latest ?: return null
        if (callbacks.bound === pending) return null
        return {
            if (callbacks.latest === pending && callbacks.bound !== pending) {
                pending.onEvent = null
                callbacks.latest = callbacks.bound
            }
        }
    }

    internal fun onHostChanged(session: MaxNativeFeedSession, attached: Boolean) {
        val callbacks = keyed.values.firstOrNull { it.session === session }?.callbacks ?: return
        // A successor can request this key before the old binding closes. Release
        // only the callback that was current when that binding was attached.
        if (attached) callbacks.bound = callbacks.latest
        else {
            callbacks.bound?.onEvent = null
            callbacks.bound = null
        }
    }

    private class SessionDelivery(var onEvent: ((MaxAdEvent) -> Unit)?) {
        var previous: SessionDelivery? = null
        var cancelled = false
    }

    private class SessionCallbacks {
        var latest: SessionDelivery? = null
        var bound: SessionDelivery? = null
        fun emit(event: MaxAdEvent) { (bound ?: latest)?.onEvent?.invoke(event) }
    }

    private class KeyedSession(
        val session: MaxNativeFeedSession,
        val placement: MaxPlacement,
        val policy: MaxNativePoolPolicy,
        val retention: MaxNativeRetentionPolicy,
        val reuseUnshownAds: Boolean,
        val callbacks: SessionCallbacks,
    )

    override suspend fun setMemoryPressure(value: MaxNativeMemoryPressure): Unit = withContext(dispatcher) {
        hostPressure = value
        applyMemoryPressure()
    }

    internal fun reportSystemMemoryPressure(value: MaxNativeMemoryPressure) {
        scope.launch {
            systemPressure = value
            applyMemoryPressure()
        }
    }

    private fun applyMemoryPressure() {
        val value = maxOf(systemPressure, hostPressure)
        if (value == pressure.value) return
        pressure.value = value
        if (value != MaxNativeMemoryPressure.Normal) {
            cancelAbandoned()
            while (evictReusable()) { /* Drain reusable creatives. */ }
        }
        if (value == MaxNativeMemoryPressure.Critical) {
            sessions.toList().forEach { it.trimForCriticalPressure() }
        }
        if (value == MaxNativeMemoryPressure.Moderate) {
            while (occupied > speculationBudget && sessions.any { it.evictPrefetched() }) { /* Drain speculative inventory. */ }
        }
        schedule()
    }

    internal fun cache(placement: MaxPlacement, policy: MaxNativePoolPolicy, lease: MaxNativeLease): Boolean {
        if (!reuseState.value || limits.reusableAds == 0 || limits.reusableAdsPerPlacement == 0 || limits.reuseLifetime == Duration.ZERO || !allowed ||
            pressure.value != MaxNativeMemoryPressure.Normal || !lease.reusable || lease.expiredAt(inventoryRevision.value)
        ) return false
        while (reusable.count { it.placement == placement } >= limits.reusableAdsPerPlacement) evictReusable(placement)
        while (reusable.size >= limits.reusableAds) evictReusable()
        val record = ReusableAd(placement, policy, lease)
        reusable.addLast(record)
        lease.routeEventsTo {}
        val revision = inventoryRevision.value
        record.expiry = scope.launch(dispatcher) {
            val vendorExpired = lease.creative.vendorExpired ?: MutableStateFlow(false)
            withTimeoutOrNull(minOf(limits.reuseLifetime, lease.remainingReuseLifetime)) {
                combine(adPermission, inventoryRevision, vendorExpired, lease.reuseInvalidation ?: MutableStateFlow(false)) { permitted, current, expired, used ->
                    !permitted || current != revision || expired || used
                }.first { it }
            }
            if (reusable.remove(record)) {
                lease.destroy()
                release()
                schedule()
            }
        }
        return true
    }

    private fun evictReusable(placement: MaxPlacement? = null): Boolean {
        val record = reusable.firstOrNull { placement == null || it.placement == placement } ?: return false
        reusable.remove(record)
        record.expiry?.cancel()
        record.lease.destroy()
        release()
        return true
    }

    internal fun borrow(receiver: MaxNativeFeedSession, placement: MaxPlacement, policy: MaxNativePoolPolicy): MaxNativeLease? {
        val record = reusable.firstOrNull {
            it.placement == placement && it.policy.sameInventoryPolicy(policy) && it.lease.reusable && !it.lease.expiredAt(inventoryRevision.value)
        }
        if (record != null) {
            reusable.remove(record)
            record.expiry?.cancel()
            return record.lease
        }
        return sessions.firstNotNullOfOrNull { donor -> if (donor === receiver) null else donor.offer(placement, policy) }
    }

    internal fun remove(session: MaxNativeFeedSession) {
        sessions.remove(session)
        parked.remove(session)
        inactive.remove(session)?.cancel()
        keyed.entries.removeAll {
            val entry = it.value
            if (entry.session !== session) return@removeAll false
            entry.callbacks.bound = null
            entry.callbacks.latest = null
            true
        }
        publish()
    }

    internal fun release() {
        occupied--
        publish()
    }

    internal fun finishLoad(kept: Boolean) {
        loading--
        if (!kept) occupied--
        publish()
        schedule()
    }

    internal fun schedule() {
        if (scheduling || !scope.isActive || !allowed || pressure.value == MaxNativeMemoryPressure.Critical) return
        scheduling = true
        try {
            while (scope.isActive && allowed && pressure.value != MaxNativeMemoryPressure.Critical) {
                if (sessions.any { it.tryBorrowForVisible() }) continue
                val demand = sessions.firstOrNull { it.hasVisibleDemand() }
                if (demand != null) {
                    val blocker = abandoned.values.firstOrNull { it.owner === demand }
                        ?: abandoned.values.firstOrNull { loading >= maximumConcurrentLoads || occupied >= maximumAds }
                    if (blocker != null) { blocker.cancel(); return }
                }
                val visible = sessions.firstOrNull { it.prepareVisibleLoad() }
                val next = visible ?: sessions.firstOrNull { it.canStart() } ?: return
                if (visible != null && abandoned.isNotEmpty() && (loading >= maximumConcurrentLoads || occupied >= maximumAds)) {
                    abandoned.values.first().cancel()
                    return // Its finally releases the reservation and schedules the visible demand.
                }
                if (loading >= maximumConcurrentLoads) return
                val budget = if (visible != null) maximumAds else speculationBudget
                if (occupied >= budget) {
                    if (visible == null || (!evictReusable() && sessions.none { it.evictPrefetched() })) return
                    if (occupied >= budget) return
                }
                loading++
                occupied++
                sessions.remove(next)
                sessions.add(next)
                next.startLoad()
                publish()
            }
        } finally {
            scheduling = false
        }
    }
}

/**
 * Schedules Native ads by stable slot ID for one screen. Submit the current viewport with
 * [updateWindow] and collect [state]. For keyed sessions, use [attachHost] to obtain an
 * exclusive binding and send lifecycle and window updates through that binding.
 */
public class MaxNativeFeedSession internal constructor(
    private val manager: MaxNativeFeedManager,
    private val defaultPlacement: MaxPlacement,
    private val policy: MaxNativePoolPolicy,
    private val retention: MaxNativeRetentionPolicy,
    private val allowReuse: Boolean,
    private val onEvent: (MaxAdEvent) -> Unit,
    private val releaseCallback: () -> Unit,
    private val createInventory: (MaxPlacement) -> NativeFeedInventory,
) : MaxNativeFeedControl {
    private val reuseUnshownAds: Boolean get() = allowReuse && manager.reuseUnshownAds.value
    private val inventories = mutableMapOf<MaxPlacement, NativeFeedInventory>()
    private var activeInventory: NativeFeedInventory? = null
    private val slots = linkedMapOf<String, Slot>()
    private val snapshot = MutableStateFlow<Map<String, MaxNativeSlotState>>(emptyMap())
    override val state: StateFlow<Map<String, MaxNativeSlotState>> = snapshot.asStateFlow()
    private var window = MaxNativeFeedWindow(emptyList())
    private var active = true
    private var closed = false
    private val lifecycleState = MutableStateFlow(MaxNativeFeedStatus.Active)
    override val status: StateFlow<MaxNativeFeedStatus> = lifecycleState.asStateFlow()
    private val hosts = NativeHostHandoff(
        this, manager.dispatcher, accepts = { !closed },
        pendingCleanup = { manager.pendingDeliveryCleanup(this) },
        attached = {
            manager.onHostChanged(this, attached = true)
            manager.onActivityChanged(this, active)
        },
        detached = {
            manager.onHostChanged(this, attached = false)
            if (active) setActive(false) else if (!closed) manager.onActivityChanged(this, active = false)
        },
    )
    internal val owner: Any? get() = hosts.current ?: manager.currentDelivery(this)
    internal val awaitingResume: Boolean
        get() = active && status.value == MaxNativeFeedStatus.Parked
    internal val canReplace: Boolean
        get() = hosts.current == null && (status.value == MaxNativeFeedStatus.Inactive || status.value == MaxNativeFeedStatus.Parked)
    private var loading = false

    private var currentAdmission = manager.adPermission.value to manager.inventoryRevision.value
    private val admitted: Boolean
        get() = manager.allowed && currentAdmission.first && currentAdmission.second == manager.inventoryRevision.value
    private val admission = manager.scope.launch {
        combine(manager.adPermission, manager.inventoryRevision, ::Pair).collect { admission ->
            if (admission != currentAdmission && !closed) {
                currentAdmission = admission
                slots.values.forEach(::discard)
                slots.clear()
                reconcile()
                pruneInventories()
                manager.schedule()
            }
        }
    }

    private val capacity = manager.scope.launch(manager.dispatcher) {
        manager.state.collect {
            if (awaitingResume) {
                tryResume()
                manager.schedule()
            }
        }
    }

    /** Updates viewport and prefetch priorities, and releases inventory outside the window. */
    override suspend fun updateWindow(window: MaxNativeFeedWindow): Unit = withContext(manager.dispatcher) {
        if (!closed) {
            this@MaxNativeFeedSession.window = window.copy(
                visible = window.visible.toList(), prefetch = window.prefetch.toList(), retained = window.retained.toList(),
                placements = window.placements.mapValues { it.value.feedSnapshot() },
            )
            if (lifecycleState.value == MaxNativeFeedStatus.Parked && active) tryResume()
            reconcile()
            pruneInventories()
            manager.schedule()
        }
    }

    /** Revokes the previous host. Close the returned binding when its host leaves. */
    override suspend fun attachHost(): MaxNativeFeedBinding = hosts.attach()

    /** Pausing trims to the inactive retention budget and preserves the last requested window. */
    override suspend fun setActive(active: Boolean): Unit = withContext(manager.dispatcher) {
        if (!closed) {
            val changed = this@MaxNativeFeedSession.active != active
            this@MaxNativeFeedSession.active = active
            if (lifecycleState.value == MaxNativeFeedStatus.Parked) {
                if (active) tryResume()
            } else if (changed) {
                lifecycleState.value = if (active) MaxNativeFeedStatus.Active else MaxNativeFeedStatus.Inactive
                reconcile()
                pruneInventories()
                manager.onActivityChanged(this@MaxNativeFeedSession, active)
            }
            manager.schedule()
        }
    }

    private suspend fun tryResume() {
        if (manager.resume(this)) {
            lifecycleState.value = MaxNativeFeedStatus.Active
            reconcile()
        }
    }

    internal suspend fun park() {
        lifecycleState.value = MaxNativeFeedStatus.Parked
        clearInventory()
        inventories.values.toList().forEach { it.close() }
        inventories.clear()
    }

    internal suspend fun evict(key: String?) {
        // Grant only the host that still owns this parked session the right to recover.
        hosts.current?.onEvicted = { listener ->
            when {
                key == null -> manager.open(defaultPlacement, policy, retention, allowReuse, listener)
                manager.hasSession(key) -> null
                else -> manager.session(key, defaultPlacement, policy, retention, allowReuse, listener)
            }
        }
        close()
    }

    /** Makes failed slots eligible for scheduling again, subject to current demand and capacity. */
    override suspend fun retryFailed(): Unit = withContext(manager.dispatcher) {
        slots.values.forEach { it.failed = false }
        publish()
        manager.schedule()
    }

    /** Reserves a lease for one native view. The platform confirms the attachment. */
    public suspend fun mount(slotId: String): MaxNativeLease? = mount(slotId) { true }

    /**
     * Reserves a ready, visible slot only when [canRender] accepts its creative and layout space.
     * Returns null when unavailable. Pair a successful reservation with [release] even if the
     * native view never attaches.
     */
    override suspend fun mount(slotId: String, canRender: (MaxNativeLease) -> Boolean): MaxNativeLease? {
        var acquired: MaxNativeLease? = null
        try {
            return withContext(manager.dispatcher) {
                val slot = slots[slotId] ?: return@withContext null
                val lease = slot.lease ?: return@withContext null
                if (!active || slotId !in window.visible || slot.reserved || slot.mounted || lease.platformBindingActive) return@withContext null
                if (!admitted || lease.expiredAt(manager.inventoryRevision.value)) {
                    discard(slot)
                    publish()
                    manager.schedule()
                    return@withContext null
                }
                if (!canRender(lease)) return@withContext null
                if (!admitted || slots[slotId] !== slot || slot.lease !== lease || slot.reserved || slot.mounted) {
                    return@withContext null
                }
                acquired = lease
                slot.reserved = true
                lease.retainPlatformView = retention.retainMountedAds
                if (lease.retainPlatformView) {
                    lease.watchHost = { awaitDestruction ->
                        manager.scope.launch(manager.dispatcher) {
                            awaitDestruction()
                            if (isActive && slot.lease === lease && slots[slotId] === slot) {
                                discard(slot)
                                slot.mounted = false
                                publish()
                                manager.schedule()
                            }
                        }
                    }
                }
                lease.onPlatformReleased = { if (slot.lease === lease) publish() }
                lease.renderResult = { error ->
                    if (slots[slotId] === slot && slot.lease === lease && slot.reserved) {
                        slot.reserved = false
                        if (!admitted || lease.expiredAt(manager.inventoryRevision.value)) {
                            discard(slot)
                        } else if (error == null) {
                            slot.mounted = true
                        } else {
                            discard(slot)
                            slot.failed = error.kind != MaxAdErrorKind.NotReady
                            slot.error = error
                        }
                        publish()
                        manager.schedule()
                    }
                }
                publish()
                lease
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { acquired?.let { release(slotId, it) } }
            throw cancelled
        }
    }

    /** Returns the matching reservation or mounted view to this session. Stale releases have no effect. */
    override suspend fun release(slotId: String, lease: MaxNativeLease): Unit = manager.dispatcher.nativeCleanup {
        val slot = slots[slotId]
        if (slot?.lease === lease) {
            val expired = lease.expiredAt(manager.inventoryRevision.value)
            if (slot.reserved && !lease.claimed && !expired) {
                lease.forgetHost()
                lease.renderResult = null
                slot.reserved = false
            } else if (slot.mounted && retention.retainMountedAds && lease.boundPlatformView != null &&
                !expired && manager.adPermission.value &&
                manager.memoryPressure.value != MaxNativeMemoryPressure.Critical
            ) {
                slot.mounted = false
                slot.reserved = false
                lease.renderResult = null
            } else {
                // A displayed view can outlive the pool TTL. Once released, that slot
                // must be eligible for fresh inventory when it becomes visible again.
                slot.mounted = !expired && slot.mounted
                discard(slot)
            }
            publish()
            manager.schedule()
        }
    }

    /** Permanently releases this session's slots and its place in the manager's session budget. */
    override suspend fun close(): Unit = manager.dispatcher.nativeCleanup {
        if (!closed) {
            closed = true
            releaseCallback()
            lifecycleState.value = MaxNativeFeedStatus.Closed
            hosts.revoke()
            admission.cancel()
            capacity.cancel()
            slots.values.forEach { discard(it, keepUnshown = reuseUnshownAds) }
            slots.clear()
            publish()
            manager.remove(this@MaxNativeFeedSession)
            pruneInventories()
            manager.schedule()
        }
    }

    internal suspend fun clearInventory() {
        manager.cancelAbandoned(this)
        slots.values.forEach(::discard)
        slots.clear()
        publish()
        pruneInventories()
    }

    private fun reconcile() {
        val inWindow = window.visible + window.prefetch + window.retained
        val wanted = when {
            lifecycleState.value == MaxNativeFeedStatus.Parked || closed || !manager.adPermission.value -> emptyList()
            active -> inWindow
            else -> inWindow.filter { id ->
                slots[id]?.let { it.lease != null && (!it.mounted || retention.retainMountedAds) && !it.reserved } == true
            }.take(retention.inactiveAds)
        }
        val retained = wanted.toSet()
        val visible = if (active) window.visible.toSet() else emptySet()
        val removed = slots.filter { (id, slot) ->
            id !in retained || slot.placement != placementFor(id) ||
                id !in visible && (slot.reserved || slot.mounted && !retention.retainMountedAds)
        }
        val reusable = mutableListOf<Slot>()
        for ((id, slot) in removed) {
            slots.remove(id)
            val lease = slot.lease
            if (reuseUnshownAds && active && !slot.mounted && !slot.reserved && lease != null && lease.reusable &&
                !lease.expiredAt(manager.inventoryRevision.value)
            ) {
                slot.expiry?.cancel()
                reusable.add(slot)
            } else {
                discard(slot, keepUnshown = reuseUnshownAds)
            }
        }
        for (id in wanted) {
            if (id in slots) continue
            val placement = placementFor(id)
            val index = reusable.indexOfFirst { it.placement == placement }
            val slot = if (index >= 0) reusable.removeAt(index) else Slot(placement)
            slots[id] = slot
            slot.lease?.let { watchExpiration(id, slot, it) }
        }
        reusable.forEach { discard(it, keepUnshown = true) }
        if (active && reuseUnshownAds) {
            for (id in window.visible) {
                val target = slots[id]?.takeIf { it.waiting } ?: continue
                val unused = unclaimedSpeculative(target.placement) ?: continue
                attachReady(id, target, detachReady(unused))
            }
        }
        publish()
    }

    private fun placementFor(id: String): MaxPlacement = window.placements[id] ?: defaultPlacement

    private suspend fun pruneInventories() {
        val inUse = slots.values.mapTo(mutableSetOf()) { it.placement }
        val unused = inventories.filter { (placement, inventory) ->
            placement !in inUse && inventory !== activeInventory
        }
        for ((placement, inventory) in unused) {
            inventories.remove(placement)
            inventory.close()
        }
    }

    private fun unclaimedSpeculative(placement: MaxPlacement? = null): Slot? {
        val candidates = if (active) window.retained.asReversed() + window.prefetch.asReversed() else slots.keys.toList()
        return candidates.firstNotNullOfOrNull { id ->
            slots[id]?.takeIf {
                !it.mounted && !it.reserved && it.lease != null &&
                    (placement == null || it.placement == placement && it.lease?.reusable == true &&
                        it.lease?.expiredAt(manager.inventoryRevision.value) == false)
            }
        }
    }

    private fun detachReady(slot: Slot): MaxNativeLease {
        slot.expiry?.cancel()
        return checkNotNull(slot.lease).also { slot.lease = null }
    }

    private fun attachReady(id: String, slot: Slot, lease: MaxNativeLease) {
        slot.lease = lease
        lease.routeEventsTo(onEvent)
        watchExpiration(id, slot, lease)
    }

    internal fun offer(placement: MaxPlacement, policy: MaxNativePoolPolicy): MaxNativeLease? {
        if (!reuseUnshownAds || !this.policy.sameInventoryPolicy(policy)) return null
        val slot = unclaimedSpeculative(placement) ?: return null
        val lease = detachReady(slot)
        publish()
        return lease
    }

    internal fun tryBorrowForVisible(): Boolean {
        if (!reuseUnshownAds || closed || !active || !admitted) return false
        val id = window.visible.firstOrNull { slots[it]?.waiting == true } ?: return false
        val slot = checkNotNull(slots[id])
        val local = unclaimedSpeculative(slot.placement)
        val lease = if (local != null) {
            detachReady(local)
        } else {
            if (slots.values.count { it.lease != null || it.loading } >= policy.capacity) return false
            manager.borrow(this, slot.placement, policy) ?: return false
        }
        attachReady(id, slot, lease)
        publish()
        return true
    }

    internal fun trimForCriticalPressure() {
        slots.filterNot { (id, slot) -> active && id in window.visible && slot.mounted }.values.forEach { slot ->
            discard(slot)
            slot.mounted = false
        }
        publish()
    }

    internal fun hasVisibleDemand(): Boolean = !closed && active && admitted && window.visible.any { slots[it]?.waiting == true }

    internal fun prepareVisibleLoad(): Boolean {
        if (loading || !hasVisibleDemand()) return false
        if (slots.values.count { it.lease != null } >= policy.capacity && !evictPrefetched()) return false
        return canStart(visibleOnly = true)
    }

    internal fun canStart(visibleOnly: Boolean = false): Boolean =
        !closed && active && admitted && !loading && slots.values.count { it.lease != null } < policy.capacity &&
            (window.visible + if (visibleOnly) emptyList() else window.prefetch).any { slots[it]?.waiting == true }

    internal fun evictPrefetched(): Boolean {
        val slot = unclaimedSpeculative() ?: return false
        discard(slot)
        publish()
        return true
    }

    internal fun startLoad() {
        val revision = manager.inventoryRevision.value
        val id = (window.visible + window.prefetch).first { slots[it]?.waiting == true }
        val slot = checkNotNull(slots[id])
        loading = true
        slot.loading = true
        manager.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var requestInventory: NativeFeedInventory? = null
            var keptLate = false
            try {
                yield()
                if (slot.abandoned || !admitted || revision != manager.inventoryRevision.value) return@launch
                val inventory = inventories.getOrPut(slot.placement) { createInventory(slot.placement) }
                requestInventory = inventory
                activeInventory = inventory
                val (lease, error) = inventory.load()
                if (slots[id] !== slot || slot.abandoned || closed || !admitted || revision != manager.inventoryRevision.value) {
                    if (lease != null) {
                        keptLate = slot.abandoned && reuseUnshownAds && manager.cacheLate(slot.placement, policy, lease)
                        if (!keptLate) lease.destroy()
                    }
                } else {
                    slot.failed = lease == null
                    slot.error = error
                    if (lease != null) attachReady(id, slot, lease)
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { requestInventory?.clear() }
                throw cancelled
            } catch (_: Exception) {
                slot.failed = true
                slot.error = MaxAdError(MaxAdErrorKind.Load, "The native feed could not load an ad.")
            } finally {
                slot.loading = false
                slot.request = null
                activeInventory = null
                loading = false
                manager.finishLate(slot)
                // A synchronous Ready observer can release the lease immediately.
                // Settle its loading reservation before exposing it to that observer.
                manager.finishLoad(keptLate || slot.lease != null)
                publish()
                withContext(NonCancellable) { pruneInventories() }
            }
        }.also { slot.request = it }
        publish()
    }

    private fun watchExpiration(id: String, slot: Slot, lease: MaxNativeLease) {
        slot.expiry = manager.scope.launch {
            val expiration = lease.creative.vendorExpired
            val expiredByVendor = if (expiration == null) {
                delay(lease.remainingLifetime)
                false
            } else {
                withTimeoutOrNull(lease.remainingLifetime) { expiration.first { it } } == true
            }
            if (slots[id] !== slot || slot.lease !== lease) return@launch
            if (slot.mounted && active && id in window.visible && !expiredByVendor) {
                // A currently displayed view can stay until its native SDK expiration or disposal.
                expiration?.first { it } ?: return@launch
            }
            slot.expiry = null
            discard(slot)
            slot.mounted = false
            publish()
            manager.schedule()
        }
    }

    private fun discard(slot: Slot, keepUnshown: Boolean = false) {
        val eligible = keepUnshown && !slot.reserved && !slot.mounted
        slot.reserved = false
        val request = slot.request
        if (eligible && reuseUnshownAds && request != null) {
            if (!slot.abandoned) {
                slot.abandoned = true
                activeInventory?.abandon()
                manager.retainLate(this, slot) { slot.abandoned = false; request.cancel() }
            }
        } else {
            slot.abandoned = false
            request?.cancel()
        }
        slot.expiry?.cancel()
        slot.lease?.let {
            slot.lease = null
            it.forgetHost()
            if (!eligible || !manager.cache(slot.placement, policy, it)) {
                it.destroy()
                manager.release()
            }
        }
    }

    private fun publish() {
        snapshot.value = slots.mapValues { (id, slot) ->
            val lease = slot.lease
            when {
                slot.mounted && lease != null && active && id in window.visible -> MaxNativeSlotState.Mounted(lease.info)
                slot.reserved && lease != null -> MaxNativeSlotState.Reserved(lease.info)
                lease != null && (slot.mounted || lease.platformBindingActive) -> MaxNativeSlotState.Retained(lease.info)
                lease != null && active && id in window.visible -> MaxNativeSlotState.Ready(lease.info)
                lease != null && active && id in window.prefetch -> MaxNativeSlotState.Prefetched(lease.info)
                lease != null -> MaxNativeSlotState.Retained(lease.info)
                slot.mounted -> MaxNativeSlotState.Consumed
                slot.loading -> MaxNativeSlotState.Loading
                slot.failed -> MaxNativeSlotState.Failed(slot.error)
                else -> MaxNativeSlotState.Waiting
            }
        }
    }

    private class Slot(val placement: MaxPlacement) {
        var lease: MaxNativeLease? = null
        var request: Job? = null
        var abandoned = false
        var expiry: Job? = null
        var mounted = false
        var reserved = false
        var loading = false
        var failed = false
        var error: MaxAdError? = null
        val waiting: Boolean get() = lease == null && !mounted && !failed && !loading
    }
}

/** A revocable host binding. Calls from a superseded host have no effect on its successor. */
public class MaxNativeFeedBinding internal constructor(
    private val session: MaxNativeFeedControl,
    private val dispatcher: CoroutineDispatcher,
    owned: Boolean,
    private val detach: suspend (MaxNativeFeedBinding) -> Unit = { session.setActive(false) },
) : MaxNativeFeedHost {
    private val ownership = MutableStateFlow(owned)
    override val isCurrent: StateFlow<Boolean> = ownership.asStateFlow()
    internal var onEvicted: (suspend ((MaxAdEvent) -> Unit) -> MaxNativeFeedSession?)? = null

    /** Recover a host evicted by the parked-session limit. Never replace a newer owner of its key. */
    @MaxPlatformViewApi
    public suspend fun reopenAfterEviction(onEvent: (MaxAdEvent) -> Unit): MaxNativeFeedSession? {
        var opened: MaxNativeFeedSession? = null
        var owner: Any? = null
        try {
            return withContext(dispatcher) {
                val reopen = onEvicted ?: return@withContext null
                opened = reopen(onEvent)
                owner = opened?.owner
                onEvicted = null
                opened
            }
        } catch (cancelled: CancellationException) {
            dispatcher.nativeCleanup {
                // Another host can acquire this key while the caller is resuming.
                opened?.takeIf { it.owner === owner }?.close()
            }
            throw cancelled
        }
    }

    override suspend fun updateWindow(window: MaxNativeFeedWindow): Unit = withContext(dispatcher) {
        if (ownership.value) session.updateWindow(window)
    }

    override suspend fun setActive(active: Boolean): Unit = withContext(dispatcher) {
        if (ownership.value) session.setActive(active)
    }

    override suspend fun close(): Unit = withContext(NonCancellable) {
        withContext(dispatcher) {
            if (ownership.value) {
                revoke()
                detach(this@MaxNativeFeedBinding)
            }
        }
    }

    internal fun revoke() { ownership.value = false }
}

/** Reusable host ownership for injected Native feed implementations. Call on the supplied UI dispatcher. */
public class MaxNativeFeedHostOwner(
    private val session: MaxNativeFeedControl,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val hosts = NativeHostHandoff(session, dispatcher)
    public suspend fun attach(): MaxNativeFeedHost = hosts.attach()
    public suspend fun close(): Unit = dispatcher.nativeCleanup { hosts.close() }
}

/** Commit only after a caller crossing dispatchers has received its binding. */
private class NativeHostHandoff(
    private val session: MaxNativeFeedControl,
    private val dispatcher: CoroutineDispatcher,
    private val accepts: () -> Boolean = { true },
    private val pendingCleanup: () -> (() -> Unit)? = { null },
    private val attached: suspend () -> Unit = {},
    private val detached: suspend () -> Unit = { session.setActive(false) },
) {
    var current: MaxNativeFeedBinding? = null
        private set
    private var issued = 0L
    private var committed = 0L

    suspend fun attach(): MaxNativeFeedBinding {
        var ticket = 0L
        var pending: MaxNativeFeedBinding? = null
        var cleanup: (() -> Unit)? = null
        try {
            val binding = withContext(dispatcher) {
                ticket = ++issued
                cleanup = pendingCleanup()
                MaxNativeFeedBinding(session, dispatcher, accepts()) { released ->
                    if (current === released) {
                        current = null
                        detached()
                    }
                }.also { pending = it }
            }
            dispatcher.nativeCleanup {
                if (!accepts() || ticket < committed) {
                    binding.revoke()
                } else {
                    committed = ticket
                    val previous = current
                    current = binding
                    previous?.revoke()
                    attached()
                }
            }
            return binding
        } catch (cancelled: CancellationException) {
            dispatcher.nativeCleanup {
                pending?.let { candidate ->
                    if (current === candidate) candidate.close()
                    else {
                        candidate.revoke()
                        if (ticket == issued) cleanup?.invoke()
                        if (current == null && ticket == issued && accepts()) detached()
                    }
                }
            }
            throw cancelled
        }
    }

    fun revoke() {
        committed = ++issued
        val previous = current
        current = null
        previous?.revoke()
    }

    suspend fun close() {
        committed = ++issued
        current?.close()
    }
}

internal interface NativeFeedInventory {
    fun abandon() {}
    suspend fun load(): Pair<MaxNativeLease?, MaxAdError?>
    suspend fun clear()
    suspend fun close()
}

private class PoolFeedInventory(
    placement: MaxPlacement,
    policy: MaxNativePoolPolicy,
    onEvent: (MaxAdEvent) -> Unit,
) : NativeFeedInventory {
    private var lastError: MaxAdError? = null
    private val pool = MaxNativePool(placement, policy) { event ->
        if (event is MaxAdEvent.LoadFailed) lastError = event.error
        onEvent(event)
    }

    override fun abandon() { pool.stopRetrying() }

    override suspend fun load(): Pair<MaxNativeLease?, MaxAdError?> {
        lastError = null
        pool.preload(1, MaxLoadOrigin.NativeFeed)
        val lease = pool.take()
        return lease to if (lease == null) lastError else null
    }
    override suspend fun clear() = pool.clear()
    override suspend fun close() = pool.close()
}

private fun MaxPlacement.feedSnapshot(): MaxPlacement =
    copy(networkExtras = networkExtras.toMap(), localExtras = localExtras.snapshot())

private suspend fun MaxNativePoolPolicy.withContextTag(): MaxNativePoolPolicy =
    if (loadTag == null) copy(loadTag = currentCoroutineContext()[MaxLoadTag]?.value) else this

private fun MaxNativePoolPolicy.sameInventoryPolicy(other: MaxNativePoolPolicy): Boolean =
    copy(loadTag = null) == other.copy(loadTag = null)
