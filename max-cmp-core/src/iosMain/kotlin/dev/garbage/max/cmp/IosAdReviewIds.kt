@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.garbage.max.cmp

import platform.Foundation.NSLock
import platform.Foundation.NSMapTable
import platform.Foundation.NSPointerFunctionsObjectPointerPersonality
import platform.Foundation.NSPointerFunctionsStrongMemory
import platform.Foundation.NSPointerFunctionsWeakMemory
import platform.darwin.NSObject
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAd
import swiftPMImport.io.github.garbagecan1024.max.cmp.core.MAAdReviewDelegateProtocol

// MAX holds its delegates weakly. The table keeps only weak native creative identities.
internal val iosAdReviewIds = IosAdReviewIds()

internal class IosAdReviewIds : NSObject(), MAAdReviewDelegateProtocol {
    private val lock = NSLock()
    private val ids = NSMapTable(
        keyOptions = NSPointerFunctionsWeakMemory or NSPointerFunctionsObjectPointerPersonality,
        valueOptions = NSPointerFunctionsStrongMemory,
        capacity = 0uL,
    )

    override fun didGenerateCreativeIdentifier(creativeIdentifier: String, forAd: MAAd) =
        record(creativeIdentifier, forAd)

    fun record(id: String, ad: NSObject) {
        if (id.isBlank()) return
        lock.lock()
        try {
            ids.setObject(id, forKey = ad)
        } finally {
            lock.unlock()
        }
    }

    operator fun get(ad: NSObject): String? {
        lock.lock()
        return try {
            ids.objectForKey(ad) as? String
        } finally {
            lock.unlock()
        }
    }
}
