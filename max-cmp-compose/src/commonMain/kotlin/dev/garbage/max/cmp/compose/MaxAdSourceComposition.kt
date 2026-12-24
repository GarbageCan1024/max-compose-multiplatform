package dev.garbage.max.cmp.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import dev.garbage.max.cmp.MaxAdSource
import dev.garbage.max.cmp.MaxAdManager
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.MaxAds
import dev.garbage.max.cmp.MaxBannerControl
import dev.garbage.max.cmp.MaxNativeFeedControl
import dev.garbage.max.cmp.MaxNoOpAds

/**
 * Supplies request permission, inventory changes and diagnostics to this subtree.
 * Defaults to [MaxAds]. Supply a [MaxAdManager] to also handle banner and feed requests.
 */
public val LocalMaxAdSource: ProvidableCompositionLocal<MaxAdSource> = staticCompositionLocalOf { MaxAds }

@Composable
internal fun maxAdsAllowed(): Boolean {
    return LocalMaxAdSource.current.canRequestAds.collectAsState().value
}

/** Looks up placements by stable app-defined IDs. IDs must be unique within the list. */
public class MaxPlacements(placements: List<MaxPlacement>) {
    private val byId = placements.associateBy { it.id }
    init { require(byId.size == placements.size) }

    public operator fun get(id: String): MaxPlacement? = byId[id]
}

/** Placement lookup for this subtree. Empty until provided by the host. */
public val LocalMaxPlacements: ProvidableCompositionLocal<MaxPlacements> =
    staticCompositionLocalOf { MaxPlacements(emptyList()) }

/** Returns the current manager or [MaxNoOpAds] when the source only supplies diagnostics and permission. */
@Composable
public fun rememberMaxAdManager(): MaxAdManager = LocalMaxAdSource.current as? MaxAdManager ?: MaxNoOpAds

/** Returns the current placement or null when [id] is absent from [LocalMaxPlacements]. */
@Composable
public fun maxPlacement(id: String): MaxPlacement? = LocalMaxPlacements.current[id]


/** Optional Compose presentation for a host-supplied ad manager. MAX uses its native renderer by default. */
public interface MaxAdRenderer {
    @Composable
    public fun Banner(controller: MaxBannerControl, modifier: Modifier)

    @Composable
    public fun NativeSlot(session: MaxNativeFeedControl, slotId: String, modifier: Modifier)
}

/** Renderer for injected banner and feed controls. Leave unset to use MAX platform views. */
public val LocalMaxAdRenderer: ProvidableCompositionLocal<MaxAdRenderer?> = staticCompositionLocalOf { null }
