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

/** Keep visible IDs first. Prefetch IDs are ordered from nearest to furthest. */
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

public sealed interface MaxNativeSlotState {
    public data object Waiting : MaxNativeSlotState
    public data object Loading : MaxNativeSlotState
    public data class Retained(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data class Prefetched(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data class Ready(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data class Reserved(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data class Mounted(public val info: MaxNativeInfo) : MaxNativeSlotState
    public data object Consumed : MaxNativeSlotState
    public data class Failed(public val error: MaxAdError?) : MaxNativeSlotState
}

public data class MaxNativeFeedInventoryState(
    public val sessions: Int,
    public val readyOrMounted: Int,
    public val loading: Int,
    public val inactiveSessions: Int = 0,
    public val parkedSessions: Int = 0,
)

public enum class MaxNativeMemoryPressure { Normal, Moderate, Critical }

public data class MaxNativeRetentionPolicy(
    public val inactiveAds: Int = 1,
    public val retainMountedAds: Boolean = true,
) {
    init { require(inactiveAds >= 0) }
}

/** Process budget for speculative inventory, inactive keyed sessions and unshown reuse. */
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

public enum class MaxNativeFeedStatus { Active, Inactive, Parked, Closed }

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
    public suspend fun setReuseUnshownAds(enabled: Boolean)
    public suspend fun awaitCapacity()
    public suspend fun open(
        placement: MaxPlacement, policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        reuseUnshownAds: Boolean = true, onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl
    public suspend fun open(
        placement: MaxPlacement, policy: MaxNativePoolPolicy, retention: MaxNativeRetentionPolicy,
        reuseUnshownAds: Boolean = true, onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl
    public suspend fun session(
        key: String, placement: MaxPlacement, policy: MaxNativePoolPolicy = MaxNativePoolPolicy(),
        retention: MaxNativeRetentionPolicy = MaxNativeRetentionPolicy(),
        reuseUnshownAds: Boolean = true, onEvent: (MaxAdEvent) -> Unit = {},
    ): MaxNativeFeedControl
    public suspend fun closeSession(key: String)
    public suspend fun clear()
    public suspend fun setMemoryPressure(value: MaxNativeMemoryPressure)
}

/** Shares an inventory and request limit across all feed sessions created by this manager. */
public class MaxNativeFeedManager internal constructor(
    override val maximumAds: Int,
    override val maximumConcurrentLoads: Int,
    internal val dispatcher: CoroutineDispatcher,
    internal val scope: CoroutineScope,
    internal val adPermission: StateFlow<Boolean>,
    internal val inventoryRevision: StateFlow<Long>,
    override val limits: MaxNativeFeedLimits = MaxNativeFeedLimits(),
    private val inventory: (MaxPlacement, MaxNativePoolPolicy, (MaxAdEvent) -> Unit) -> NativeFeedInventory,
) : MaxNativeFeedControls {
    public constructor(maximumAds: Int = 6, maximumConcurrentLoads: Int = 2) :
        this(maximumAds, maximumConcurrentLoads, MaxNativeFeedLimits())

    public constructor(maximumAds: Int, maximumConcurrentLoads: Int, limits: MaxNativeFeedLimits) : this(
        maximumAds, maximumConcurrentLoads, Dispatchers.Main.immediate,
        CoroutineScope(SupervisorJob() + Dispatchers.Main), MaxAds.canRequestAds, MaxAds.adInventoryRevision,
        limits, ::PoolFeedInventory,
    )

    init {
        require(maximumAds > 0 && maximumConcurrentLoads in 1..maximumAds)
    }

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
        Unit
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
                MaxNativeFeedSession(
                    this@MaxNativeFeedManager, placement.feedSnapshot(), taggedPolicy, retention, reuseUnshownAds, onEvent,
                ) { inventory(it, taggedPolicy, onEvent) }.also {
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

    /** Retrieves the existing session for a key when its configuration matches. */
    override suspend fun session(
        key: String,
        placement: MaxPlacement,
        policy: MaxNativePoolPolicy,
        retention: MaxNativeRetentionPolicy,
        reuseUnshownAds: Boolean,
        onEvent: (MaxAdEvent) -> Unit,
    ): MaxNativeFeedSession = withContext(dispatcher) {
        require(key.isNotBlank())
        val snapshot = placement.feedSnapshot()
        val taggedPolicy = policy.withContextTag()
        val previous = keyed[key]
        if (previous != null && previous.session.status.value == MaxNativeFeedStatus.Parked &&
            (previous.placement != snapshot || !previous.policy.sameInventoryPolicy(taggedPolicy) ||
                previous.retention != retention || previous.reuseUnshownAds != reuseUnshownAds)
        ) previous.session.close()
        val existing = keyed[key]
        if (existing != null) {
            require(existing.placement == snapshot && existing.policy.sameInventoryPolicy(taggedPolicy) &&
                existing.retention == retention && existing.reuseUnshownAds == reuseUnshownAds)
            existing.events.onEvent = onEvent
            existing.session
        } else {
            val events = NativeLeaseEvents(onEvent)
            open(snapshot, taggedPolicy, retention, reuseUnshownAds) { events.onEvent(it) }.also {
                keyed[key] = KeyedSession(it, snapshot, taggedPolicy, retention, reuseUnshownAds, events)
            }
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
        while (parked.size > limits.maxSessions) parked.first().close()
        publish()
        schedule()
    }

    internal suspend fun resume(session: MaxNativeFeedSession): Boolean {
        if (session in sessions) return true
        if (session !in parked) return false
        while (sessions.size >= limits.maxSessions) {
            val oldest = inactive.keys.firstOrNull() ?: return false
            park(oldest)
        }
        parked.remove(session)
        sessions.add(session)
        publish()
        return true
    }

    override suspend fun closeSession(key: String): Unit = withContext(dispatcher) {
        keyed[key]?.session?.close()
    }

    /** Releases current inventory and keeps session handles. The next window update can refill them. */
    override suspend fun clear(): Unit = withContext(dispatcher) {
        cancelAbandoned()
        sessions.toList().forEach { it.clearInventory() }
        while (evictReusable()) { /* Drain reusable creatives. */ }
    }

    private data class KeyedSession(
        val session: MaxNativeFeedSession,
        val placement: MaxPlacement,
        val policy: MaxNativePoolPolicy,
        val retention: MaxNativeRetentionPolicy,
        val reuseUnshownAds: Boolean,
        val events: NativeLeaseEvents,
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
        if (!reuseState.value || limits.reusableAds == 0 || limits.reusableAdsPerPlacement == 0 || limits.reuseLifetime == Duration.ZERO || !adPermission.value ||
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
        keyed.entries.removeAll { it.value.session === session }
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
        if (scheduling || !scope.isActive || !adPermission.value || pressure.value == MaxNativeMemoryPressure.Critical) return
        scheduling = true
        try {
            while (scope.isActive && adPermission.value) {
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

/** Maintains ad leases by stable slot ID for a single screen or list. */
public class MaxNativeFeedSession internal constructor(
    private val manager: MaxNativeFeedManager,
    private val defaultPlacement: MaxPlacement,
    private val policy: MaxNativePoolPolicy,
    private val retention: MaxNativeRetentionPolicy,
    private val allowReuse: Boolean,
    private val onEvent: (MaxAdEvent) -> Unit,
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
    private var hostBinding: MaxNativeFeedBinding? = null
    private var loading = false

    private var currentAdmission = manager.adPermission.value to manager.inventoryRevision.value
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
            if (!closed && active && lifecycleState.value == MaxNativeFeedStatus.Parked) {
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

    /** Gives a new host exclusive control of the window and lifecycle of this session. */
    override suspend fun attachHost(): MaxNativeFeedBinding = withContext(manager.dispatcher) {
        val binding = MaxNativeFeedBinding(this@MaxNativeFeedSession, manager.dispatcher, !closed, ::detachHost)
        if (!closed) {
            hostBinding?.revoke()
            hostBinding = binding
            manager.onActivityChanged(this@MaxNativeFeedSession, active)
        }
        binding
    }

    internal suspend fun detachHost(binding: MaxNativeFeedBinding) {
        if (hostBinding === binding) {
            hostBinding = null
            if (active) setActive(false) else if (!closed) manager.onActivityChanged(this, active = false)
        }
    }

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

    override suspend fun retryFailed(): Unit = withContext(manager.dispatcher) {
        slots.values.forEach { it.failed = false }
        publish()
        manager.schedule()
    }

    /** Reserves a lease for one native view. The platform confirms the attachment. */
    public suspend fun mount(slotId: String): MaxNativeLease? = mount(slotId) { true }

    /** Reserves only when [canRender] accepts the creative and available layout space. */
    override suspend fun mount(slotId: String, canRender: (MaxNativeLease) -> Boolean): MaxNativeLease? {
        var acquired: MaxNativeLease? = null
        try {
            return withContext(manager.dispatcher) {
                val slot = slots[slotId] ?: return@withContext null
                val lease = slot.lease ?: return@withContext null
                if (!active || slotId !in window.visible || slot.reserved || slot.mounted || lease.platformBindingActive) return@withContext null
                if (!manager.adPermission.value || lease.expiredAt(manager.inventoryRevision.value)) {
                    discard(slot)
                    publish()
                    manager.schedule()
                    return@withContext null
                }
                if (!canRender(lease)) return@withContext null
                acquired = lease
                slot.reserved = true
                lease.retainPlatformView = retention.retainMountedAds
                lease.onPlatformReleased = { if (slot.lease === lease) publish() }
                lease.renderResult = { error ->
                    if (slots[slotId] === slot && slot.lease === lease && slot.reserved) {
                        slot.reserved = false
                        if (error == null) {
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

    override suspend fun release(slotId: String, lease: MaxNativeLease): Unit = withContext(manager.dispatcher) {
        val slot = slots[slotId]
        if (slot?.lease === lease) {
            if (slot.reserved && !lease.claimed && !lease.expiredAt(manager.inventoryRevision.value)) {
                lease.renderResult = null
                slot.reserved = false
            } else if (slot.mounted && retention.retainMountedAds && lease.boundPlatformView != null &&
                !lease.expiredAt(manager.inventoryRevision.value) && manager.adPermission.value &&
                manager.memoryPressure.value != MaxNativeMemoryPressure.Critical
            ) {
                slot.mounted = false
                slot.reserved = false
                lease.renderResult = null
            } else {
                slot.mounted = slot.mounted || lease.claimed
                discard(slot)
            }
            publish()
            manager.schedule()
        }
    }

    override suspend fun close(): Unit = withContext(NonCancellable + manager.dispatcher) {
        if (!closed) {
            closed = true
            lifecycleState.value = MaxNativeFeedStatus.Closed
            hostBinding?.revoke()
            hostBinding = null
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
        if (!reuseUnshownAds || closed || !active) return false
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

    internal fun hasVisibleDemand(): Boolean = !closed && active && window.visible.any { slots[it]?.waiting == true }

    internal fun prepareVisibleLoad(): Boolean {
        if (closed || !active || loading || window.visible.none { slots[it]?.waiting == true }) return false
        if (slots.values.count { it.lease != null } >= policy.capacity && !evictPrefetched()) return false
        return canStart(visibleOnly = true)
    }

    internal fun canStart(visibleOnly: Boolean = false): Boolean =
        !closed && active && !loading && slots.values.count { it.lease != null } < policy.capacity &&
            (window.visible + if (visibleOnly) emptyList() else window.prefetch).any { slots[it]?.waiting == true }

    internal fun evictPrefetched(): Boolean {
        val slot = unclaimedSpeculative() ?: return false
        discard(slot)
        publish()
        return true
    }

    internal fun startLoad() {
        val id = (window.visible + window.prefetch).first { slots[it]?.waiting == true }
        val slot = checkNotNull(slots[id])
        loading = true
        slot.loading = true
        manager.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var requestInventory: NativeFeedInventory? = null
            var keptLate = false
            try {
                yield()
                if (slot.abandoned) return@launch // Nothing was submitted before the slot left.
                val inventory = inventories.getOrPut(slot.placement) { createInventory(slot.placement) }
                requestInventory = inventory
                activeInventory = inventory
                val (lease, error) = inventory.load()
                if (slots[id] !== slot || slot.abandoned || closed) {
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
                publish()
                manager.finishLate(slot)
                manager.finishLoad(keptLate || slot.lease != null)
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

    override suspend fun updateWindow(window: MaxNativeFeedWindow): Unit = withContext(dispatcher) {
        if (ownership.value) session.updateWindow(window)
    }

    override suspend fun setActive(active: Boolean): Unit = withContext(dispatcher) {
        if (ownership.value) session.setActive(active)
    }

    override suspend fun close(): Unit = withContext(dispatcher) {
        if (ownership.value) {
            revoke()
            detach(this@MaxNativeFeedBinding)
        }
    }

    internal fun revoke() { ownership.value = false }
}

/** Reusable host ownership for injected Native feed implementations. Call on the supplied UI dispatcher. */
public class MaxNativeFeedHostOwner(
    private val session: MaxNativeFeedControl,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private var current: MaxNativeFeedBinding? = null
    public suspend fun attach(): MaxNativeFeedHost = withContext(dispatcher) {
        current?.revoke()
        MaxNativeFeedBinding(session, dispatcher, true) { binding ->
            if (current === binding) {
                current = null
                session.setActive(false)
            }
        }.also { current = it }
    }
    public suspend fun close(): Unit = withContext(dispatcher) {
        current?.revoke()
        current = null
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
