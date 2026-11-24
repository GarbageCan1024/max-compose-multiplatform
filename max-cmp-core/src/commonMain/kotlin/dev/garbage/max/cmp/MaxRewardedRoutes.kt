package dev.garbage.max.cmp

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
        val isReady: Boolean get() = !closed && ready === this
        fun begin() {
            check(!closed)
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
            if (loading === this) loading = null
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
    private var ready: Owner? = null
    private var readyAd: A? = null
    private var rejected: A? = null

    fun open(placement: MaxPlacement, event: (MaxAdEvent) -> Unit, request: (String) -> Unit, expired: (MaxAdInfo) -> Unit): Owner =
        Owner(placement, event, request, expired).also(owners::add)

    fun loaded(ad: A, info: MaxAdInfo) {
        if (!requestPending) return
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

    fun failed(error: MaxAdError) {
        val owner = loading
        loading = null
        requestPending = false
        owner?.event?.invoke(MaxAdEvent.LoadFailed(owner.placement.id, error))
    }

    fun requested(unit: String) { loading?.takeUnless { it.closed }?.request?.invoke(unit) }

    fun event(ad: A, event: (String) -> MaxAdEvent) {
        val owner = ads[ad] ?: return
        if (owner.closed) return
        val value = event(owner.placement.id)
        if ((value is MaxAdEvent.Dismissed || value is MaxAdEvent.DisplayFailed) && ready === owner) {
            ready = null
            readyAd = null
        }
        owner.event(value)
    }

    fun expired(previous: A, replacement: A, info: MaxAdInfo) {
        if (previous == rejected) {
            // An automatic replacement of cancelled inventory has the old request's parameters.
            rejected = replacement
            return
        }
        val owner = ads.remove(previous) ?: return
        if (owner.closed || ready !== owner) return
        ads[replacement] = owner
        readyAd = replacement
        owner.expired(info)
    }
}
