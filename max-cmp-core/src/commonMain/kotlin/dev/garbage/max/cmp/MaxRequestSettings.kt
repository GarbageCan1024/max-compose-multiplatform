package dev.garbage.max.cmp

/** Wrap a null [value] to clear the user identifier. Omit [MaxRequestSettings.publisher] to preserve it. */
public data class MaxPublisherIdUpdate(public val value: String?)

/**
 * A partial update for [MaxPublisherControls.updateRequestSettings]. Omitted fields remain
 * unchanged. Changing privacy flags or the publisher identifier invalidates cached inventory.
 */
public data class MaxRequestSettings(
    public val privacy: MaxPrivacy? = null,
    public val publisher: MaxPublisherIdUpdate? = null,
    public val muted: Boolean? = null,
)

/**
 * Result of a request settings update. Check the invalidation flag even on failure, as
 * interrupted native writes can invalidate inventory. Recheck [MaxAds.canRequestAds] before refilling.
 */
public sealed interface MaxRequestSettingsResult {
    public data class Applied(public val invalidatedInventory: Boolean) : MaxRequestSettingsResult
    public data object NotInitialized : MaxRequestSettingsResult
    public data class Failed(public val invalidatedInventory: Boolean, public val error: MaxAdError) : MaxRequestSettingsResult
}
