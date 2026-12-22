package dev.garbage.max.cmp

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Routes a native unit's shared rewarded listener by creative, including retired presentations. Main thread only. */
internal class MaxRewardedRoutes<A : Any>(
    private val keepNativeStateOnEmpty: Boolean = false,
    private val onEmpty: () -> Unit,
) {
    inner class Owner(
        val placement: MaxPlacement,
        val event: (MaxAdEvent) -> Unit,
        val request: (String) -> Unit,
        val expired: (MaxAdInfo) -> Unit,
    ) {
        var closed = false
            private set
        private var handedToShow = false
        val isReady: Boolean get() = !closed && !handedToShow && ready === this

        // Reserve the creative before entering MAX. An expiration callback can
        // beat the first display callback, including during the native show call.
        fun beginPresentation(): Boolean {
            if (!isReady) return false
            handedToShow = true
            return true
        }

        /** For shared units without native cancellation. The controller's load deadline bounds this wait. */
        suspend fun beginSharedRequest(nativeIdle: () -> Boolean) {
            var idleChecks = 0
            while (!closed && requestPending && loading == null) {
                // Give queued delegates time to settle. Never discard a loading, ready or showing unit.
                idleChecks = if (nativeIdle()) idleChecks + 1 else 0
                if (idleChecks >= 5) {
                    requestPending = false
                    awaitRequestStart = true
                    break
                }
                delay(250.milliseconds)
            }
            begin()
        }

        fun begin() {
            check(!closed && !handedToShow)
            // A load callback carries only a unit ID. Do not assign a cancelled request's result to a successor.
            check(!requestPending) { "The previous native rewarded request has not settled." }
            requestPending = true
            loading = this
            ready = null
            readyAd = null
        }
        fun close() {
            if (closed) return
            closed = true
            owners.remove(this)
            if (ready === this) {
                rejected = readyAd
                ready = null
                readyAd = null
            }
            ads.entries.removeAll { it.value === this }
            // Keep only request state, never the closed owner's callbacks, as the tombstone.
            if (loading === this) {
                loading = null
                awaitRequestStart = false
            }
            if (owners.isEmpty()) {
                ads.clear()
                if (!keepNativeStateOnEmpty) {
                    requestPending = false
                    rejected = null
                }
                onEmpty()
            }
        }
    }

    private val owners = mutableSetOf<Owner>()
    private val ads = mutableMapOf<A, Owner>()
    private var loading: Owner? = null
    private var requestPending = false
    private var awaitRequestStart = false
    private var ready: Owner? = null
    private var readyAd: A? = null
    private var rejected: A? = null

    fun open(placement: MaxPlacement, event: (MaxAdEvent) -> Unit, request: (String) -> Unit, expired: (MaxAdInfo) -> Unit): Owner =
        Owner(placement, event, request, expired).also(owners::add)

    fun loaded(ad: A, info: MaxAdInfo) {
        if (!requestPending) return
        if (awaitRequestStart) {
            rejected = ad
            return
        }
        val owner = loading
        loading = null
        requestPending = false
        if (owner == null) {
            rejected = ad
            return
        }
        if (ad == rejected) {
            owner.event(MaxAdEvent.LoadFailed(owner.placement.id,
                MaxAdError(MaxAdErrorKind.Load, "MAX returned inventory from a cancelled rewarded request.")))
            return
        }
        if (ad in ads) {
            owner.event(MaxAdEvent.LoadFailed(owner.placement.id,
                MaxAdError(MaxAdErrorKind.Load, "MAX returned inventory owned by another presentation.")))
            return
        }
        rejected = null
        ads[ad] = owner
        ready = owner
        readyAd = ad
        owner.event(MaxAdEvent.Loaded(owner.placement.id, info))
    }

    fun failed(error: MaxAdError, synchronous: Boolean = false) {
        if (awaitRequestStart && !synchronous) return
        awaitRequestStart = false
        val owner = loading
        loading = null
        requestPending = false
        owner?.event?.invoke(MaxAdEvent.LoadFailed(owner.placement.id, error))
    }

    fun requested(unit: String) {
        val owner = loading ?: return
        awaitRequestStart = false
        owner.request(unit)
    }

    fun event(ad: A, event: (String) -> MaxAdEvent) {
        val owner = ads[ad] ?: return
        if (owner.closed) return
        val value = event(owner.placement.id)
        if ((value is MaxAdEvent.Displayed || value is MaxAdEvent.Dismissed || value is MaxAdEvent.DisplayFailed) && ready === owner) {
            ready = null
            readyAd = null
        }
        owner.event(value)
    }

    fun expired(previous: A, replacement: A, info: MaxAdInfo) {
        if (previous == rejected) {
            // An automatic replacement of cancelled inventory has the old request's parameters.
            if (replacement !in ads) rejected = replacement
            return
        }
        // MAX can deliver expiry after display or dismissal. That creative still
        // owns its reward and revenue callbacks until the driver retires.
        val owner = ads[previous] ?: return
        if (!owner.isReady || readyAd != previous) return
        if (replacement == rejected || (replacement != previous && replacement in ads)) {
            // Do not offer another presentation's creative to this owner.
            ready = null
            readyAd = null
            return
        }
        ads.remove(previous)
        ads[replacement] = owner
        readyAd = replacement
        owner.expired(info)
    }
}
