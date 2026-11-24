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

/** Provide an alternate admission and diagnostic source for this part of the composition. */
public val LocalMaxAdSource: ProvidableCompositionLocal<MaxAdSource> = staticCompositionLocalOf { MaxAds }

@Composable
internal fun maxAdsAllowed(): Boolean {
    return LocalMaxAdSource.current.canRequestAds.collectAsState().value
}

/** Resolves active placement configuration by a stable app-defined ID. */
public class MaxPlacements(placements: List<MaxPlacement>) {
    private val byId = placements.associateBy { it.id }
    init { require(byId.size == placements.size) }

    public operator fun get(id: String): MaxPlacement? = byId[id]
}

public val LocalMaxPlacements: ProvidableCompositionLocal<MaxPlacements> =
    staticCompositionLocalOf { MaxPlacements(emptyList()) }

@Composable
public fun rememberMaxAdManager(): MaxAdManager = LocalMaxAdSource.current as? MaxAdManager ?: MaxNoOpAds

@Composable
public fun maxPlacement(id: String): MaxPlacement? = LocalMaxPlacements.current[id]


/** Optional Compose presentation for a host-supplied ad manager. MAX uses its native renderer by default. */
public interface MaxAdRenderer {
    @Composable
    public fun Banner(controller: MaxBannerControl, modifier: Modifier)

    @Composable
    public fun NativeSlot(session: MaxNativeFeedControl, slotId: String, modifier: Modifier)
}

public val LocalMaxAdRenderer: ProvidableCompositionLocal<MaxAdRenderer?> = staticCompositionLocalOf { null }
