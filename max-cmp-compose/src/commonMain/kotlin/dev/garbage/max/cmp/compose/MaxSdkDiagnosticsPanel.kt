package dev.garbage.max.cmp.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Development controls for the supplied manager; never creates a separate SDK singleton. */
@Composable
public fun MaxSdkDiagnosticsPanel(
    modifier: Modifier = Modifier,
    manager: MaxAdManager = rememberMaxAdManager(),
    consentConfiguration: MaxConsentConfiguration = MaxConsentConfiguration(),
) {
    val state by manager.state.collectAsState()
    val allowed by manager.canRequestAds.collectAsState()
    val consent by manager.consent.collectAsState()
    val scope = rememberCoroutineScope()
    var result by remember(manager) { mutableStateOf<String?>(null) }
    var busy by remember(manager) { mutableStateOf(false) }
    fun act(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try { result = action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { result = "The operation failed." }
            finally { busy = false }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(if (manager === MaxNoOpAds) "No ad manager provided. Supply LocalMaxAdSource to connect your SDK." else "MAX SDK")
        BasicText("State: ${state.diagnosticDetail()} · Can request ads: $allowed")
        val diagnostics = manager.diagnostics
        if (diagnostics != null) {
            val startup by diagnostics.adapterStartup.collectAsState()
            var version by remember(diagnostics) { mutableStateOf<String?>(null) }
            var networks by remember(diagnostics) { mutableStateOf<List<MaxMediatedNetwork>>(emptyList()) }
            var diagnosticError by remember(diagnostics) { mutableStateOf<String?>(null) }
            LaunchedEffect(diagnostics, state, startup) {
                try {
                    version = diagnostics.sdkVersion()
                    networks = diagnostics.mediatedNetworks()
                    diagnosticError = null
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { diagnosticError = "Diagnostics unavailable." }
            }
            BasicText("SDK version: ${version ?: "—"} · Adapter startup: ${startup.diagnosticDetail()}")
            if (networks.isEmpty()) BasicText("No mediated networks reported.")
            networks.forEach { BasicText(it.diagnosticDetail()) }
            diagnosticError?.let { BasicText(it) }
            DiagnosticAction("Refresh networks", !busy) { act {
                networks = diagnostics.mediatedNetworks()
                "${networks.size} mediated networks reported."
            } }
            DiagnosticAction("Mediation debugger", !busy) { act {
                if (diagnostics.showMediationDebugger()) "Mediation debugger opened." else "Mediation debugger unavailable."
            } }
            DiagnosticAction("Creative debugger", !busy) { act {
                if (diagnostics.showCreativeDebugger()) "Creative debugger opened." else "Creative debugger unavailable."
            } }
        } else BasicText("SDK diagnostics are unavailable for this manager.")

        BasicText(consent.diagnosticDetail())
        manager.consentControls?.let { controls ->
            val privacyAvailable by controls.privacyOptionsAvailable.collectAsState()
            var tracking by remember(controls) { mutableStateOf(MaxTrackingAuthorization.Unavailable) }
            LaunchedEffect(controls, state) {
                try { tracking = controls.trackingAuthorization() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { result = "Tracking authorization status unavailable." }
            }
            DiagnosticAction("Refresh consent", !busy) { act { controls.refreshConsent(consentConfiguration, present = true).diagnosticDetail() } }
            DiagnosticAction("Privacy options", !busy && privacyAvailable) { act { controls.showPrivacyOptions().diagnosticDetail() } }
            DiagnosticAction("Reset consent for testing", !busy) { act {
                controls.resetConsentForTesting()
                "Consent reset. Restart the process before testing SDK initialization again."
            } }
            BasicText("Tracking authorization: $tracking")
            DiagnosticAction("Request tracking authorization", !busy && tracking != MaxTrackingAuthorization.Unavailable) { act {
                tracking = controls.requestTrackingAuthorization()
                "Tracking authorization: $tracking"
            } }
        }
        manager.publisherControls?.let { controls ->
            val publisher by controls.publisherInfo.collectAsState()
            BasicText(publisher.diagnosticDetail())
        }
        manager.nativeFeeds?.let { feeds ->
            val inventory by feeds.state.collectAsState()
            val reuse by feeds.reuseUnshownAds.collectAsState()
            val pressure by feeds.memoryPressure.collectAsState()
            BasicText("Native inventory: $inventory · Memory: $pressure")
            DiagnosticAction("Unshown reuse: ${if (reuse) "on" else "off"}", !busy) { act {
                feeds.setReuseUnshownAds(!reuse)
                "Unshown reuse updated."
            } }
            DiagnosticAction("Clear Native inventory", !busy) { act { feeds.clear(); "Native inventory cleared." } }
        }
        result?.let { BasicText(it) }
    }
}

@Composable
private fun DiagnosticAction(label: String, enabled: Boolean, action: () -> Unit) {
    BasicText(label, Modifier.clickable(enabled = enabled, onClick = action).padding(vertical = 8.dp))
}

internal fun MaxPublisherInfo.diagnosticDetail(): String =
    "Publisher identifier: ${if (userIdentifier.isNullOrBlank()) "unset" else "set"} · Segments: ${segments.size}"

internal fun MaxAdError.diagnosticDetail(): String = listOfNotNull(
    kind.name, platformCode?.let { "code $it" }, mediatedNetworkCode?.let { "network code $it" },
).joinToString(" · ")

internal fun MaxInitializationState.diagnosticDetail(): String = when (this) {
    is MaxInitializationState.Failed -> "Failed · ${error.diagnosticDetail()}"
    is MaxInitializationState.Ready -> "Ready · Test mode: $testModeEnabled"
    MaxInitializationState.Idle -> "Idle"
    MaxInitializationState.GatheringConsent -> "Gathering consent"
    MaxInitializationState.Initializing -> "Initializing"
}

internal fun MaxConsentState.diagnosticDetail(): String = listOfNotNull(
    "Consent: $status", "Privacy options: $privacyOptions", error?.diagnosticDetail(),
).joinToString(" · ")

private fun MaxAdapterStartup.diagnosticDetail(): String = when (this) {
    MaxAdapterStartup.Idle -> "Idle"
    is MaxAdapterStartup.Waiting -> "Waiting"
    is MaxAdapterStartup.Finished -> if (timedOut) "Timed out" else "Finished"
}

internal fun MaxMediatedNetwork.diagnosticDetail(): String = listOfNotNull(
    name ?: adapterClassName ?: "Unknown network", initializationStatus.name,
    adapterVersion?.let { "adapter $it" }, sdkVersion?.let { "SDK $it" }, adapterClassName,
).joinToString(" · ")

internal fun MaxNetworkResponse.diagnosticDetail(): String = listOfNotNull(
    network?.diagnosticDetail() ?: "Unknown network", state.name, "${latencyMillis} ms",
    if (bidding) "bidding" else "waterfall", errorCode?.let { "code $it" },
).joinToString(" · ")
