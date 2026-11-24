package dev.garbage.max.cmp

import com.applovin.mediation.MaxAd
import com.applovin.mediation.MaxAdReviewListener
import java.lang.ref.WeakReference

internal val androidAdReviewIds = AndroidAdReviewIds()

/** Ad Review IDs arrive asynchronously and belong to one native creative, not an ad unit. */
internal class AndroidAdReviewIds : MaxAdReviewListener {
    private class Entry(ad: MaxAd, val id: String) {
        val ad = WeakReference(ad)
    }

    private val entries = mutableListOf<Entry>()

    @Synchronized
    override fun onCreativeIdGenerated(creativeId: String, ad: MaxAd) {
        if (creativeId.isBlank()) return
        entries.removeAll { it.ad.get().let { stored -> stored == null || stored === ad } }
        entries += Entry(ad, creativeId)
    }

    @Synchronized
    operator fun get(ad: MaxAd): String? {
        var id: String? = null
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val stored = entry.ad.get()
            if (stored == null) iterator.remove()
            else if (stored === ad) id = entry.id
        }
        return id
    }
}
