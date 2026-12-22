package dev.garbage.max.cmp

/**
 * MAX exposes two independent setters. A synchronous rejection may follow a partial write.
 * Never manufacture a user's decision if the original native field had no value to restore.
 */
internal class MaxPrivacyWrites {
    private var needsConsent = false
    private var needsDoNotSell = false
    val needsRepair: Boolean get() = needsConsent || needsDoNotSell

    fun requireRepairValues(request: MaxPrivacy) {
        if (needsConsent && request.hasUserConsent == null || needsDoNotSell && request.doNotSell == null) {
            throw IncompletePrivacy(repairMessage())
        }
    }

    fun repairMessage(): String {
        val fields = buildList {
            if (needsConsent) add("hasUserConsent")
            if (needsDoNotSell) add("doNotSell")
        }
        return "MAX could not restore the previous privacy settings. Supply " +
            fields.joinToString(" and ") + " from the current user's choices before retrying."
    }

    fun apply(platform: MaxPlatform, request: MaxPrivacy, accept: () -> Unit) {
        requireRepairValues(request)
        val previous = platform.privacySnapshot()
        try {
            platform.setPrivacy(request)
            accept()
        } catch (failure: Exception) {
            val restore = MaxPrivacy(
                previous.hasUserConsent?.takeIf { request.hasUserConsent != null },
                previous.doNotSell?.takeIf { request.doNotSell != null },
            )
            if (restore.hasUserConsent != null || restore.doNotSell != null) {
                try {
                    platform.setPrivacy(restore)
                } catch (rollback: Exception) {
                    if (failure !== rollback) failure.addSuppressed(rollback)
                }
            }
            val current = runCatching { platform.privacySnapshot() }.getOrNull()
            if (request.hasUserConsent != null && (current == null || current.hasUserConsent != previous.hasUserConsent)) {
                needsConsent = true
            }
            if (request.doNotSell != null && (current == null || current.doNotSell != previous.doNotSell)) {
                needsDoNotSell = true
            }
            throw failure
        }
        needsConsent = false
        needsDoNotSell = false
    }
}

internal class IncompletePrivacy(message: String) : IllegalStateException(message)
