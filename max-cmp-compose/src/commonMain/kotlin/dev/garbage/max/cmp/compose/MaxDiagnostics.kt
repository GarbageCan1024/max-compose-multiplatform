package dev.garbage.max.cmp.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.MaxAdError
import dev.garbage.max.cmp.MaxAdErrorKind
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAdInfo
import dev.garbage.max.cmp.MaxAdSource
import dev.garbage.max.cmp.MaxLoadResult
import dev.garbage.max.cmp.MaxWaterfall
import dev.garbage.max.cmp.MaxAds
import dev.garbage.max.cmp.MaxLoadTelemetry
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlin.time.Clock
import kotlin.time.Instant

/** An ad event or load measurement stamped with the recorder's local sequence and receipt time. */
public sealed interface MaxDiagnosticEntry {
    public val sequence: Long
    public val receivedAt: Instant?
    public data class AdEvent(public val event: MaxAdEvent, override val sequence: Long = 0, override val receivedAt: Instant? = null) : MaxDiagnosticEntry
    public data class Load(public val telemetry: MaxLoadTelemetry, override val sequence: Long = 0, override val receivedAt: Instant? = null) : MaxDiagnosticEntry
}

/** Event categories available in [MaxDiagnosticFilter]. */
public enum class MaxDiagnosticGroup { Load, Revenue, Interaction, Lifecycle, Reward }

/** Severity used to filter recorded diagnostics independently of the SDK logging level. */
public enum class MaxDiagnosticSeverity { Info, Warning, Error }

/**
 * Applies all supplied criteria together. Text fields match case-insensitive substrings.
 * Empty sets allow any value. [loadsOnly] restricts the result to load telemetry.
 */
public data class MaxDiagnosticFilter(
    public val severity: MaxDiagnosticSeverity? = null,
    public val placement: String = "",
    public val eventType: String = "",
    public val loadsOnly: Boolean = false,
    public val group: MaxDiagnosticGroup? = null,
    public val tag: String = "",
    public val groups: Set<MaxDiagnosticGroup> = emptySet(),
    public val severities: Set<MaxDiagnosticSeverity> = emptySet(),
) {
    public fun matches(entry: MaxDiagnosticEntry): Boolean {
        if (group != null && group != entry.group) return false
        if (groups.isNotEmpty() && entry.group !in groups) return false
        if (severities.isNotEmpty() && entry.severity !in severities) return false
        if (!entry.loadTag.orEmpty().contains(tag.trim(), ignoreCase = true)) return false
        if (loadsOnly && entry !is MaxDiagnosticEntry.Load) return false
        if (severity != null && severity != entry.severity) return false
        return entry.placementId.contains(placement.trim(), ignoreCase = true) &&
            entry.type.contains(eventType.trim(), ignoreCase = true)
    }
}

/** Groups load telemetry and ad events by the operation they describe. */
public val MaxDiagnosticEntry.group: MaxDiagnosticGroup
    get() = when (this) {
        is MaxDiagnosticEntry.Load -> MaxDiagnosticGroup.Load
        is MaxDiagnosticEntry.AdEvent -> when (event) {
            is MaxAdEvent.Loaded, is MaxAdEvent.LoadFailed, is MaxAdEvent.Expired -> MaxDiagnosticGroup.Load
            is MaxAdEvent.Paid -> MaxDiagnosticGroup.Revenue
            is MaxAdEvent.Clicked, is MaxAdEvent.Expanded, is MaxAdEvent.Collapsed -> MaxDiagnosticGroup.Interaction
            is MaxAdEvent.RewardEarned -> MaxDiagnosticGroup.Reward
            else -> MaxDiagnosticGroup.Lifecycle
        }
    }

/** Host-supplied tag on load start and finish records. Other entries return null. */
public val MaxDiagnosticEntry.loadTag: String?
    get() = when (this) {
        is MaxDiagnosticEntry.AdEvent -> null
        is MaxDiagnosticEntry.Load -> when (val trace = telemetry) {
            is MaxLoadTelemetry.Started -> trace.request.tag
            is MaxLoadTelemetry.Finished -> trace.request.tag
            else -> null
        }
    }

/** Maps the event or load result to the severity displayed in diagnostics. */
public val MaxDiagnosticEntry.severity: MaxDiagnosticSeverity
    get() = when (this) {
        is MaxDiagnosticEntry.AdEvent -> when (event) {
            is MaxAdEvent.LoadFailed -> event.error.toSeverity()
            is MaxAdEvent.DisplayFailed -> MaxDiagnosticSeverity.Error
            is MaxAdEvent.Expired -> MaxDiagnosticSeverity.Warning
            else -> MaxDiagnosticSeverity.Info
        }
        is MaxDiagnosticEntry.Load -> when (val trace = telemetry) {
            is MaxLoadTelemetry.Started -> MaxDiagnosticSeverity.Info
            is MaxLoadTelemetry.InventoryExpired -> MaxDiagnosticSeverity.Warning
            is MaxLoadTelemetry.Finished -> when (val result = trace.result) {
                is MaxLoadResult.Failed -> result.error.toSeverity()
                is MaxLoadResult.NoFill, MaxLoadResult.TimedOut -> MaxDiagnosticSeverity.Warning
                else -> MaxDiagnosticSeverity.Info
            }
        }
    }

private fun MaxAdError.toSeverity(): MaxDiagnosticSeverity = when {
    kind == MaxAdErrorKind.Timeout || platformCode == 204L -> MaxDiagnosticSeverity.Warning
    else -> MaxDiagnosticSeverity.Error
}

private val MaxDiagnosticEntry.placementId: String
    get() = when (this) {
        is MaxDiagnosticEntry.AdEvent -> event.placementId
        is MaxDiagnosticEntry.Load -> when (val load = telemetry) {
            is MaxLoadTelemetry.Started -> load.request.placementId
            is MaxLoadTelemetry.Finished -> load.request.placementId
            is MaxLoadTelemetry.InventoryExpired -> load.placementId
        }
    }

private val MaxDiagnosticEntry.type: String
    get() = when (this) {
        is MaxDiagnosticEntry.AdEvent -> event::class.simpleName.orEmpty()
        is MaxDiagnosticEntry.Load -> when (val trace = telemetry) {
            is MaxLoadTelemetry.Started -> "LoadStarted"
            is MaxLoadTelemetry.Finished -> "LoadFinished ${trace.result::class.simpleName}"
            is MaxLoadTelemetry.InventoryExpired -> "InventoryExpired"
        }
    }

/**
 * Keeps the latest [capacity] events and load measurements in memory, newest first.
 * Use one recording coroutine per instance. Cancelling it stops collection and preserves history.
 */
public class MaxDiagnosticsRecorder(public val capacity: Int = 40, private val clock: () -> Instant = { Clock.System.now() }) {
    init { require(capacity > 0) }

    private val recording = MutableStateFlow(false)
    private var nextSequence = 0L
    private val history = MutableStateFlow<List<MaxDiagnosticEntry>>(emptyList())
    public val entries: StateFlow<List<MaxDiagnosticEntry>> = history.asStateFlow()

    /** Collects until the caller cancels. Start one collector per recorder. */
    public suspend fun record(): Unit = record(MaxAds)

    /** Collects from [source] until cancelled. A second simultaneous collector throws [IllegalStateException]. */
    public suspend fun record(source: MaxAdSource) {
        check(recording.compareAndSet(false, true)) { "This recorder already has a collector." }
        try {
            merge(
                source.events.map { MaxDiagnosticEntry.AdEvent(it) },
                source.loadTelemetry.map { MaxDiagnosticEntry.Load(it) },
            ).collect { entry ->
                val sequence = ++nextSequence
                val received = clock()
                val stamped = when (entry) {
                    is MaxDiagnosticEntry.AdEvent -> entry.copy(sequence = sequence, receivedAt = received)
                    is MaxDiagnosticEntry.Load -> entry.copy(sequence = sequence, receivedAt = received)
                }
                history.update { (listOf(stamped) + it).take(capacity) }
            }
        } finally {
            recording.value = false
        }
    }

    /** Clears history without stopping the collector or resetting its sequence. */
    public fun clear() { history.value = emptyList() }

}

/** Collects [LocalMaxAdSource] for the lifetime of this composition. Changing the source or capacity resets history. */
@Composable
public fun rememberMaxDiagnosticsRecorder(capacity: Int = 40): MaxDiagnosticsRecorder {
    val source = LocalMaxAdSource.current
    val recorder = remember(capacity, source) { MaxDiagnosticsRecorder(capacity) }
    LaunchedEffect(recorder, source) { recorder.record(source) }
    return recorder
}

/** Embeds recent MAX load and presentation events in the app's development UI. */
@Composable
public fun MaxDiagnosticsPanel(
    recorder: MaxDiagnosticsRecorder,
    modifier: Modifier = Modifier,
) {
    val entries by recorder.entries.collectAsState()
    var filter by remember { mutableStateOf(MaxDiagnosticFilter()) }
    var selected by remember { mutableStateOf<MaxDiagnosticEntry?>(null) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(if (filter.loadsOnly) "Show all events" else "Show loads only",
                Modifier.clickable { filter = filter.copy(loadsOnly = !filter.loadsOnly) }.padding(8.dp))
            BasicText("Clear", Modifier.clickable { selected = null; recorder.clear() }.padding(8.dp))
        }
        for (group in MaxDiagnosticGroup.entries) {
            BasicText("${if (group in filter.groups) "✓ " else ""}${group.name}", Modifier.clickable {
                filter = filter.copy(groups = if (group in filter.groups) filter.groups - group else filter.groups + group)
            }.padding(4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (severity in MaxDiagnosticSeverity.entries) {
                BasicText("${if (severity in filter.severities) "✓ " else ""}${severity.name}", Modifier.clickable {
                    filter = filter.copy(severities = if (severity in filter.severities) filter.severities - severity else filter.severities + severity)
                }.padding(4.dp))
            }
        }
        DiagnosticQuery("Load tag", filter.tag) { filter = filter.copy(tag = it) }
        DiagnosticQuery("Placement", filter.placement) { filter = filter.copy(placement = it) }
        DiagnosticQuery("Event type", filter.eventType) { filter = filter.copy(eventType = it) }
        val matches = entries.filter(filter::matches)
        if (matches.isEmpty()) {
            BasicText(if (entries.isEmpty()) "No MAX events recorded." else "No matching MAX events.")
        }
        for (entry in matches) {
            val response = entry.response()
            if (response == null) {
                BasicText("#${entry.sequence} ${entry.receivedAt ?: ""} ${entry.label()}")
            } else {
                BasicText("#${entry.sequence} ${entry.receivedAt ?: ""} ${entry.label()}", Modifier.clickable { selected = if (selected == entry) null else entry })
                if (selected == entry) MaxDiagnosticResponse(response)
            }
        }
    }
}

@Composable
private fun DiagnosticQuery(label: String, value: String, onValueChange: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(label)
        BasicTextField(value, onValueChange, Modifier.weight(1f).border(1.dp, Color.Gray).padding(4.dp),
            singleLine = true)
    }
}

private fun MaxDiagnosticEntry.label(): String = when (this) {
    is MaxDiagnosticEntry.Load -> when (val trace = telemetry) {
        is MaxLoadTelemetry.Started -> listOfNotNull(trace.request.placementId, "#${trace.request.id}", trace.request.origin.name, trace.request.tag)
            .joinToString(" · ")
        is MaxLoadTelemetry.Finished ->
            listOfNotNull(trace.request.placementId, "#${trace.request.id}", trace.result::class.simpleName,
                "${trace.elapsedMillis} ms", trace.request.tag).joinToString(" · ")
        is MaxLoadTelemetry.InventoryExpired -> "${trace.placementId} · Inventory expired"
    }
    is MaxDiagnosticEntry.AdEvent -> {
        val detail = event.diagnosticDetail()
        listOf(event.placementId, event::class.simpleName.orEmpty(), detail).filter { it.isNotBlank() }.joinToString(" · ")
    }
}

/** Details already reported by the SDK, without discarding reward or impression correlation. */
public fun MaxAdEvent.diagnosticDetail(): String = when (this) {
    is MaxAdEvent.Loaded -> listOfNotNull(ad.networkName, ad.waterfall?.name, ad.instanceId?.let { "inst $it" }).joinToString(" · ")
    is MaxAdEvent.LoadFailed -> listOfNotNull(error.platformCode?.let { "code $it" }, error.message).joinToString(" · ")
    is MaxAdEvent.DisplayFailed -> listOfNotNull(error.platformCode?.let { "code $it" }, error.message).joinToString(" · ")
    is MaxAdEvent.Paid -> "${value.amountUsd} ${value.currencyCode} · ${value.precision.name}" + (ad.instanceId?.let { " · inst $it" } ?: "")
    is MaxAdEvent.RewardEarned -> "${reward.amount} ${reward.label}"
    is MaxAdEvent.Displayed -> ad.instanceId?.let { "inst $it" } ?: "displayed"
    is MaxAdEvent.Clicked -> ad.instanceId?.let { "inst $it" } ?: "clicked"
    is MaxAdEvent.Expanded -> ad.instanceId?.let { "inst $it" } ?: "expanded"
    is MaxAdEvent.Collapsed -> ad.instanceId?.let { "inst $it" } ?: "collapsed"
    is MaxAdEvent.Dismissed -> "dismissed"
    is MaxAdEvent.Expired -> "expired"
}

private data class DiagnosticResponse(val ad: MaxAdInfo?, val waterfall: MaxWaterfall?)

private fun MaxDiagnosticEntry.response(): DiagnosticResponse? {
    val ad = when (this) {
        is MaxDiagnosticEntry.Load -> (telemetry as? MaxLoadTelemetry.Finished)?.ad
        is MaxDiagnosticEntry.AdEvent -> when (event) {
            is MaxAdEvent.Loaded -> event.ad
            is MaxAdEvent.Paid -> event.ad
            is MaxAdEvent.Displayed -> event.ad
            is MaxAdEvent.Clicked -> event.ad
            is MaxAdEvent.Expanded -> event.ad
            is MaxAdEvent.Collapsed -> event.ad
            is MaxAdEvent.Dismissed -> event.ad
            else -> null
        }
    }
    val failure = when (this) {
        is MaxDiagnosticEntry.Load -> when (val result = (telemetry as? MaxLoadTelemetry.Finished)?.result) {
            is MaxLoadResult.Failed -> result.error
            is MaxLoadResult.NoFill -> result.error
            else -> null
        }
        is MaxDiagnosticEntry.AdEvent -> when (event) {
            is MaxAdEvent.LoadFailed -> event.error
            is MaxAdEvent.DisplayFailed -> event.error
            else -> null
        }
    }
    val waterfall = ad?.waterfall ?: failure?.waterfall
    return if (ad == null && waterfall == null) null else DiagnosticResponse(ad, waterfall)
}

@Composable
private fun MaxDiagnosticResponse(response: DiagnosticResponse) {
    Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        response.ad?.let { ad ->
            BasicText(listOfNotNull(ad.adUnitId, ad.networkName, ad.creativeId, ad.instanceId?.let { "inst $it" }).joinToString(" · "))
            BasicText(listOfNotNull(ad.placement, ad.networkPlacement, ad.dspName, ad.dspId,
                ad.adReviewCreativeId, ad.requestLatencyMillis?.let { "$it ms" }).joinToString(" · "))
        }
        response.waterfall?.let { waterfall ->
            BasicText(listOfNotNull(waterfall.name, waterfall.testName, "${waterfall.latencyMillis} ms").joinToString(" · "))
            for (network in waterfall.responses) {
                BasicText(network.diagnosticDetail())
            }
        }
    }
}
