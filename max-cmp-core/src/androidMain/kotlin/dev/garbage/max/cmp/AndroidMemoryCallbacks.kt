package dev.garbage.max.cmp

import android.content.ComponentCallbacks2
import android.content.res.Configuration

/** Keeps legacy Android memory notifications separate from the MAX bridge. */
internal class AndroidMemoryCallbacks(
    private val report: (MaxNativeMemoryPressure) -> Unit,
) : ComponentCallbacks2 {
    override fun onTrimMemory(level: Int) {
        trimPressure(level)?.let(report)
    }

    // ComponentCallbacks still requires this method. Preserve delivery on older Android versions;
    // Android 14+ no longer sends it. onTrimMemory remains the primary notification path.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() = report(MaxNativeMemoryPressure.Critical)

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
}

// The running/complete levels are deprecated since API 35 but needed for API 26-33 hosts.
// Compare ranges: Android may introduce intermediate levels, which must not be ignored.
@Suppress("DEPRECATION")
private fun trimPressure(level: Int): MaxNativeMemoryPressure? = when {
    level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> MaxNativeMemoryPressure.Critical
    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> MaxNativeMemoryPressure.Moderate
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> MaxNativeMemoryPressure.Critical
    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> MaxNativeMemoryPressure.Moderate
    else -> null
}
