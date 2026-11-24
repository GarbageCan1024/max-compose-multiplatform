package dev.garbage.max.cmp

/** A null field in [MaxRequestSettings.publisher] leaves the current publishing ID alone. */
public data class MaxPublisherIdUpdate(public val value: String?)

public data class MaxRequestSettings(
    public val privacy: MaxPrivacy? = null,
    public val publisher: MaxPublisherIdUpdate? = null,
    public val muted: Boolean? = null,
)

public sealed interface MaxRequestSettingsResult {
    public data class Applied(public val invalidatedInventory: Boolean) : MaxRequestSettingsResult
    public data object NotInitialized : MaxRequestSettingsResult
    public data class Failed(public val invalidatedInventory: Boolean, public val error: MaxAdError) : MaxRequestSettingsResult
}
