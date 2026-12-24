package dev.garbage.max.cmp.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.MaxAdManager
import dev.garbage.max.cmp.MaxFormat
import dev.garbage.max.cmp.MaxConsentConfiguration
import dev.garbage.max.cmp.MaxFullScreenControl
import dev.garbage.max.cmp.MaxInitializationState
import dev.garbage.max.cmp.MaxPlacement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pairs a test placement with the ad format configured for its MAX ad unit. */
public data class MaxDiagnosticPlacement(public val format: MaxFormat, public val placement: MaxPlacement)

/** Exercises one supplied test placement of each selected format in a development screen. */
@Composable
public fun MaxDiagnosticsLab(
    placements: List<MaxDiagnosticPlacement>,
    modifier: Modifier = Modifier,
    consentConfiguration: MaxConsentConfiguration = MaxConsentConfiguration(),
) {
    val manager = rememberMaxAdManager()
    val state by manager.state.collectAsState()
    val recorder = rememberMaxDiagnosticsRecorder()
    var selected by remember(placements) { mutableStateOf<MaxDiagnosticPlacement?>(null) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MaxSdkDiagnosticsPanel(manager = manager, consentConfiguration = consentConfiguration)
        if ((state as? MaxInitializationState.Ready)?.testModeEnabled == true && maxAdsAllowed()) {
            for (placement in placements) {
                LabAction("${placement.format} · ${placement.placement.id}") {
                    selected = if (selected == placement) null else placement
                }
            }
            selected?.let {
                when (it.format) {
                    MaxFormat.Banner -> MaxBanner(it.placement)
                    MaxFormat.Native -> MaxNativeAd(it.placement)
                    else -> MaxDiagnosticsFullScreen(it)
                }
            }
        } else {
            BasicText("Enable MAX test mode to exercise placements.")
        }
        MaxDiagnosticsPanel(recorder)
    }
}

internal suspend fun MaxAdManager.openDiagnosticFullScreen(
    placement: MaxDiagnosticPlacement,
    onError: (String) -> Unit,
): MaxFullScreenControl? = try {
    openFullScreen(placement.format, placement.placement)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: IllegalArgumentException) {
    onError("Invalid full-screen placement. Check the format and platform ad unit ID.")
    null
} catch (_: IllegalStateException) {
    onError("Could not open the full-screen placement. Check whether another controller owns it.")
    null
}

@Composable
private fun MaxDiagnosticsFullScreen(placement: MaxDiagnosticPlacement) {
    val manager = rememberMaxAdManager()
    var controller by remember(placement, manager) { mutableStateOf<MaxFullScreenControl?>(null) }
    var status by remember(placement, manager) { mutableStateOf<String?>(null) }
    var introduction by remember(placement, manager) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(placement, manager) {
        val opened = manager.openDiagnosticFullScreen(placement) { status = it } ?: return@LaunchedEffect
        controller = opened
        try {
            awaitCancellation()
        } finally {
            controller = null
            withContext(NonCancellable) { opened.close() }
        }
    }
    controller?.let { ad ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LabAction("Preload") { scope.launch { status = ad.load()::class.simpleName } }
            LabAction("Show") {
                if (placement.format == MaxFormat.RewardedInterstitial) introduction = true
                else scope.launch { status = ad.show()::class.simpleName }
            }
        }
        if (introduction) {
            BasicText("Watch the configured test ad for a reward, or skip it.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabAction("Watch") {
                    introduction = false
                    scope.launch { status = ad.show()::class.simpleName }
                }
                LabAction("Skip") { introduction = false }
            }
        }
    }
    status?.let { BasicText(it) }
}

@Composable
private fun LabAction(label: String, onClick: () -> Unit) {
    BasicText(label, Modifier.clickable(onClick = onClick).padding(8.dp))
}
