package dev.garbage.max.cmp.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.MaxAdError
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxAds
import dev.garbage.max.cmp.MaxAppOpenCoordinator
import dev.garbage.max.cmp.MaxConfiguration
import dev.garbage.max.cmp.MaxConsentConfiguration
import dev.garbage.max.cmp.MaxConsentMode
import dev.garbage.max.cmp.MaxFormat
import dev.garbage.max.cmp.MaxFullScreenAd
import dev.garbage.max.cmp.MaxInitializationState
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.MaxPreloadPolicy
import dev.garbage.max.cmp.MaxRetryBackoff
import dev.garbage.max.cmp.MaxFullScreenRequest
import dev.garbage.max.cmp.MaxStartupOptions
import dev.garbage.max.cmp.MaxShowResult
import dev.garbage.max.cmp.compose.MaxBanner
import dev.garbage.max.cmp.compose.MaxNativeFeedSlot
import dev.garbage.max.cmp.compose.MaxNativeLayoutPreview
import dev.garbage.max.cmp.compose.MaxSdkDiagnosticsPanel
import dev.garbage.max.cmp.compose.MaxDiagnosticsPanel
import dev.garbage.max.cmp.compose.rememberMaxDiagnosticsRecorder
import dev.garbage.max.cmp.compose.rememberMaxNativeFeed
import dev.garbage.max.cmp.compose.rememberMaxNativeFeedWindow
import androidx.compose.ui.text.font.FontFamily
import dev.garbage.max.cmp.compose.rememberMaxNativeFontFamily
import dev.garbage.max.cmp.nativead.MaxNativeFontFamily
import dev.garbage.max.cmp.nativead.MaxNativeTextStyle
import dev.garbage.max.cmp.nativead.MaxNativeFontWeight
import dev.garbage.max.cmp.nativead.MaxNativeButtonStyle
import dev.garbage.max.cmp.nativead.wrapContentHeight
import dev.garbage.max.cmp.nativead.MaxNativeAsset
import dev.garbage.max.cmp.nativead.MaxNativeBox
import dev.garbage.max.cmp.nativead.MaxNativeBorder
import dev.garbage.max.cmp.nativead.MaxNativeClip
import dev.garbage.max.cmp.nativead.MaxNativeAlignment
import dev.garbage.max.cmp.nativead.MaxNativeSlotStyle
import dev.garbage.max.cmp.nativead.maxNativeAdLayout
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppAdIds(
    val sdkKey: String,
    val banner: String,
    val interstitial: String,
    val rewarded: String,
    val native: String,
    val appOpen: String,
    val testDevices: String,
    val umpAppId: String,
    val umpTestDevices: String,
)

@Composable
fun MaxCmpApplication(ids: AppAdIds) {
    MaterialTheme {
        val initialization by MaxAds.state.collectAsState()
        val allowed by MaxAds.canRequestAds.collectAsState()
        val privacyOptionsAvailable by MaxAds.privacyOptionsAvailable.collectAsState()
        val scope = rememberCoroutineScope()
        val entries = remember { mutableStateListOf<String>() }
        var report by remember { mutableStateOf("") }
        var inlineAds by remember { mutableStateOf(false) }
        var previewNative by remember { mutableStateOf(false) }
        var showDiagnostics by remember { mutableStateOf(false) }
        val diagnostics = rememberMaxDiagnosticsRecorder()
        val consentConfiguration = remember(ids.umpAppId, ids.umpTestDevices) {
            MaxConsentConfiguration(
                mode = if (ids.umpAppId.isBlank()) MaxConsentMode.AppManaged
                else MaxConsentMode.GatherBeforeInitialize,
                testDeviceHashedIds = ids.umpTestDevices.asIds(),
                expectedGoogleAppId = ids.umpAppId.takeIf { it.isNotBlank() },
            )
        }

        fun log(entry: String) {
            entries.add(0, entry)
            if (entries.size > 12) entries.removeAt(entries.lastIndex)
        }

        LaunchedEffect(Unit) {
            MaxAds.events.collect { event ->
                val line = when (event) {
                    is MaxAdEvent.Loaded -> "Loaded ${event.ad.networkName.orEmpty()}"
                    is MaxAdEvent.LoadFailed -> "Load failed · ${event.error.summary()}"
                    is MaxAdEvent.DisplayFailed -> "Display failed · ${event.error.summary()}"
                    is MaxAdEvent.Paid -> "Paid ${event.value.valueMicros} µ${event.value.currencyCode} · ${event.value.precision}"
                    is MaxAdEvent.RewardEarned -> "Rewarded ${event.reward.amount} ${event.reward.label}"
                    is MaxAdEvent.Clicked -> "Clicked"
                    is MaxAdEvent.Dismissed -> "Dismissed"
                    is MaxAdEvent.Displayed -> "Displayed"
                    is MaxAdEvent.Expired -> "Expired"
                    is MaxAdEvent.Expanded -> "Expanded"
                    is MaxAdEvent.Collapsed -> "Collapsed"
                }
                log("${event.placementId} · $line")
            }
        }

        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("MAX Compose Multiplatform", style = MaterialTheme.typography.headlineSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { previewNative = !previewNative }) { Text("Native layout preview") }
                    TextButton(onClick = { showDiagnostics = !showDiagnostics }) { Text("Load diagnostics") }
                }
                if (previewNative) MaxNativeLayoutPreview(rememberVerificationNativeLayout())
                if (showDiagnostics) {
                    MaxSdkDiagnosticsPanel(manager = MaxAds, consentConfiguration = consentConfiguration)
                    MaxDiagnosticsPanel(diagnostics)
                }
                if (ids.sdkKey.isBlank() || ids.testDevices.isBlank()) {
                    Text("Configure a MAX SDK key and test device IDs to load ads.")
                } else if (initialization !is MaxInitializationState.Ready) {
                    val failure = initialization as? MaxInitializationState.Failed
                    Text(failure?.let { "Initialization failed · ${it.error.summary()}" } ?: "Connect to AppLovin MAX")
                    Button(
                        enabled = initialization == MaxInitializationState.Idle || failure != null,
                        onClick = {
                            scope.launch {
                                val status = MaxAds.initialize(
                                    MaxConfiguration(
                                        sdkKey = ids.sdkKey,
                                        testDeviceAdvertisingIds = ids.testDevices.asIds(),
                                        consent = consentConfiguration,
                                    ),
                                    MaxStartupOptions(requireTestMode = true),
                                )
                                report = if ((status as? MaxInitializationState.Ready)?.testModeEnabled == true)
                                    "MAX test mode is active." else "Verify test mode in Mediation Debugger."
                            }
                        },
                    ) { Text("Initialize MAX") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { scope.launch { MaxAds.showMediationDebugger() } }) {
                            Text("Debugger")
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val networks = MaxAds.mediatedNetworks()
                                report = networks.joinToString("\n") {
                                    "${it.name.orEmpty()} · ${it.initializationStatus}"
                                }.ifBlank { "No mediated network status available." }
                            }
                        }) { Text("Networks") }
                    }
                    TextButton(onClick = { scope.launch { MaxAds.showCreativeDebugger() } }) {
                        Text("Creative Debugger")
                    }
                    if (privacyOptionsAvailable) {
                        TextButton(onClick = { scope.launch { MaxAds.showPrivacyOptions() } }) { Text("Privacy options") }
                    }

                    if (allowed && (initialization as MaxInitializationState.Ready).testModeEnabled) {
                        FormatControls("Interstitial", MaxFormat.Interstitial, ids.interstitial)
                        FormatControls("Rewarded", MaxFormat.Rewarded, ids.rewarded, showIntroduction = true)
                        FormatControls("App Open", MaxFormat.AppOpen, ids.appOpen)
                        OutlinedButton(onClick = { inlineAds = !inlineAds }) {
                            Text(if (inlineAds) "Hide embedded ads" else "Show embedded ads")
                        }
                        if (inlineAds) {
                            ids.banner.placementOrNull("banner")?.let { MaxBanner(it, refreshInterval = 45.seconds) }
                            ids.native.placementOrNull("native")?.let { VerificationFeed(it) }
                        }
                    }
                }
                if (report.isNotBlank()) Text(report)
                if (entries.isNotEmpty()) {
                    Text("Ad events", style = MaterialTheme.typography.titleMedium)
                    entries.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable
private fun FormatControls(label: String, format: MaxFormat, id: String, showIntroduction: Boolean = false) {
    val placement = remember(id, format) { id.placementOrNull(format.name) } ?: return
    val scope = rememberCoroutineScope()
    var controller by remember(placement) { mutableStateOf<MaxFullScreenAd?>(null) }
    var openCoordinator by remember(placement) { mutableStateOf<MaxAppOpenCoordinator?>(null) }
    var showPrompt by remember(placement) { mutableStateOf(false) }
    var appOpenLoading by remember(placement) { mutableStateOf(false) }
    var allowWarmOpen by remember(placement) { mutableStateOf(false) }
    var result by remember(placement) { mutableStateOf("") }

    LaunchedEffect(placement) {
        val ad = MaxAds.fullScreen(format, placement, MaxPreloadPolicy(attempts = 2), MaxRetryBackoff())
        controller = ad
        if (format == MaxFormat.AppOpen) openCoordinator = MaxAppOpenCoordinator(ad)
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { ad.close() }
        }
    }

    LaunchedEffect(openCoordinator) {
        val coordinator = openCoordinator ?: return@LaunchedEffect
        coordinator.start(this) { allowWarmOpen }
        try {
            coordinator.returnReports.collect {
                result = it.outcome::class.simpleName.orEmpty()
                allowWarmOpen = false
            }
        } finally {
            withContext(NonCancellable) { coordinator.stop() }
        }
    }

    val ad = controller ?: return
    val loadState by ad.state.collectAsState()
    Text("$label · ${loadState::class.simpleName}")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { scope.launch { ad.load(MaxFullScreenRequest(tag = "verification-$label")) } }) { Text("Preload") }
        Button(onClick = {
            if (format == MaxFormat.AppOpen) {
                appOpenLoading = true
            } else {
                scope.launch { result = ad.show().description() }
            }
        }) { Text("Show") }
        if (format == MaxFormat.AppOpen) TextButton(onClick = { allowWarmOpen = !allowWarmOpen }) {
            Text(if (allowWarmOpen) "Disable next return" else "Allow next return")
        }
        if (showIntroduction) TextButton(onClick = { showPrompt = true }) { Text("With intro") }
    }
    if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.bodySmall)

    if (showPrompt) {
        AlertDialog(
            onDismissRequest = { showPrompt = false },
            title = { Text("Rewarded ad") },
            text = { Text("Watch an ad to earn the configured reward, or continue without it.") },
            confirmButton = {
                TextButton(onClick = {
                    showPrompt = false
                    scope.launch { result = ad.show().description() }
                }) { Text("Watch") }
            },
            dismissButton = { TextButton(onClick = { showPrompt = false }) { Text("Skip") } },
        )
    }
    if (appOpenLoading) {
        AlertDialog(
            onDismissRequest = { appOpenLoading = false },
            title = { Text("Loading") },
            text = { Text("An ad from a sponsor may appear before the app opens.") },
            confirmButton = { TextButton(onClick = { appOpenLoading = false }) { Text("Continue") } },
        )
        LaunchedEffect(Unit) {
            val coordinator = openCoordinator ?: return@LaunchedEffect
            val outcome = coordinator.showAtColdStart { appOpenLoading }
            result = outcome?.description() ?: "No eligible App Open ad."
            appOpenLoading = false
        }
    }
}

internal fun MaxAdError.summary(): String = platformCode?.let { "$kind · code $it" } ?: kind.name

private fun MaxShowResult.description(): String = when (this) {
    is MaxShowResult.Dismissed -> reward?.let { "Earned ${it.amount} ${it.label}." } ?: "Ad dismissed."
    is MaxShowResult.Unavailable -> "Ad unavailable · ${error.summary()}"
}

private fun String.placementOrNull(id: String): MaxPlacement? =
    takeIf { it.isNotBlank() }?.let { MaxPlacement(id, hostAdUnitIds(it)) }

private fun String.asIds(): List<String> = split(',').map(String::trim).filter(String::isNotEmpty)

@Composable
private fun VerificationFeed(placement: MaxPlacement) {
    val entries = remember { (0..8).map { if (it % 2 == 1) "ad-$it" else "article-$it" } }
    val listState = rememberLazyListState()
    val slots = remember(entries) {
        entries.withIndex().filter { it.value.startsWith("ad-") }.associate { it.index to it.value }
    }
    val window = rememberMaxNativeFeedWindow(listState, slots)
    val session = rememberMaxNativeFeed(placement, window)
    LazyColumn(Modifier.fillMaxWidth().height(400.dp), state = listState,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(entries, key = { it }) { id ->
            if (id.startsWith("ad-")) {
                MaxNativeFeedSlot(session, id, rememberVerificationNativeLayout(), placeholder = {
                    Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
                        Text("Advertisement", style = MaterialTheme.typography.labelSmall)
                    }
                })
            } else {
                Text("Feed item ${id.substringAfter('-')}", Modifier.fillMaxWidth().padding(20.dp))
            }
        }
    }
}

@Composable
private fun rememberVerificationNativeLayout(): dev.garbage.max.cmp.nativead.MaxNativeAdLayout {
    val family = rememberMaxNativeFontFamily(FontFamily.Serif)
    return remember(family) { verificationNativeLayout(family) }
}

private fun verificationNativeLayout(family: MaxNativeFontFamily) = maxNativeAdLayout(
    gapDp = 8.5f,
    box = MaxNativeBox(paddingDp = 12, backgroundColor = 0xfff4f6f8.toInt(),
        border = MaxNativeBorder(1, 0xffc6ccd2.toInt()), clip = MaxNativeClip.Rounded(12)),
) {
    row(gapDp = 8) {
        asset(MaxNativeAsset.Icon, heightDp = 40, box = MaxNativeBox(widthDp = 40, clip = MaxNativeClip.Circle))
        column(gapDp = 2) {
            attribution("Sponsored")
            asset(MaxNativeAsset.Title, MaxNativeSlotStyle(family = family),
                box = MaxNativeBox().wrapContentHeight(),
                textStyle = MaxNativeTextStyle(fontSizeSp = 17.5f, fontWeight = MaxNativeFontWeight.Medium, maxLines = 3))
            asset(MaxNativeAsset.Advertiser)
        }
        asset(MaxNativeAsset.PrivacyOptions)
    }
    box(horizontalAlignment = MaxNativeAlignment.End, verticalAlignment = MaxNativeAlignment.End) {
        asset(MaxNativeAsset.Media, heightDp = 120, box = MaxNativeBox(clip = MaxNativeClip.Rounded(8)))
        text("Sponsored media", 20, MaxNativeBox(widthDp = 108, backgroundColor = 0xfff4f6f8.toInt()))
    }
    spacer(4)
    asset(MaxNativeAsset.Body, MaxNativeSlotStyle(alignment = MaxNativeAlignment.Start))
    asset(MaxNativeAsset.StarRating)
    callToAction(MaxNativeButtonStyle(radiusDp = 7.5f))
}

internal expect fun hostAdUnitIds(id: String): MaxAdUnitIds
