package dev.garbage.max.cmp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Severity in ascending order for [MaxLogger.minLevel]. */
public enum class MaxLogLevel { Verbose, Debug, Info, Warn, Error }

/** Selects the [MaxLogger.debugEnabled] or [MaxLogger.releaseEnabled] switch. */
public enum class MaxLogBuildMode { Debug, Release }

/** Receives enabled wrapper diagnostics at or above the minimum level instead of the platform log. */
public fun interface MaxLogSink {
    /** Runs on the logging thread. Redact host-supplied messages and exceptions before exporting them. */
    public fun log(level: MaxLogLevel, tag: String, message: String, throwable: Throwable?)
}

/**
 * Controls wrapper diagnostics independently of [MaxConfiguration.verboseLogging] and ad
 * events. Debug output is enabled by default and release output is disabled. Settings
 * are thread-safe. Each call uses a snapshot of the settings at the time of logging.
 *
 * The built-in platform logger omits exceptions and suppresses messages with recognizable
 * sensitive fields. Never include credentials or personal data in a message.
 *
 * ```kotlin
 * MaxLogger.enabled = true
 * MaxLogger.debugEnabled = true
 * MaxLogger.releaseEnabled = false
 * MaxLogger.minLevel = MaxLogLevel.Warn
 * ```
 */
public object MaxLogger {
    public const val TAG: String = "MaxCMP"
    private val dispatcher = MaxLogDispatcher(platform = ::logToMaxPlatform)

    /** Master switch for platform output and custom sinks. Default true. */
    public var enabled: Boolean
        get() = dispatcher.enabled
        set(value) { dispatcher.enabled = value }
    /** Allows output in debug mode when [enabled] is true. */
    public var debugEnabled: Boolean
        get() = dispatcher.debugEnabled
        set(value) { dispatcher.debugEnabled = value }
    /** Opts into release logging when [enabled] is true. */
    public var releaseEnabled: Boolean
        get() = dispatcher.releaseEnabled
        set(value) { dispatcher.releaseEnabled = value }
    /**
     * Optional host override. Null uses Android's installed application debug flag or the iOS
     * Kotlin/Native binary mode. Before Android installation, automatic mode is Release.
     */
    public var buildMode: MaxLogBuildMode?
        get() = dispatcher.buildMode
        set(value) { dispatcher.buildMode = value }
    /** Lowest severity sent to the active destination. Defaults to [MaxLogLevel.Verbose]. */
    public var minLevel: MaxLogLevel
        get() = dispatcher.minLevel
        set(value) { dispatcher.minLevel = value }
    /**
     * Replaces the platform logger. The sink receives messages and exceptions explicitly supplied
     * by the host unchanged. If it throws, the entry is dropped without forwarding it elsewhere.
     */
    public var sink: MaxLogSink?
        get() = dispatcher.sink
        set(value) { dispatcher.sink = value }

    public fun v(message: String): Unit = dispatcher.log(MaxLogLevel.Verbose, message)
    public fun d(message: String): Unit = dispatcher.log(MaxLogLevel.Debug, message)
    public fun i(message: String): Unit = dispatcher.log(MaxLogLevel.Info, message)
    public fun w(message: String): Unit = dispatcher.log(MaxLogLevel.Warn, message)
    public fun w(message: String, throwable: Throwable?): Unit = dispatcher.log(MaxLogLevel.Warn, message, throwable)
    public fun e(message: String): Unit = dispatcher.log(MaxLogLevel.Error, message)
    public fun e(message: String, throwable: Throwable?): Unit = dispatcher.log(MaxLogLevel.Error, message, throwable)
}

internal expect fun logToMaxPlatform(level: MaxLogLevel, tag: String, message: String)

internal expect fun maxLogBuildMode(): MaxLogBuildMode

// Callback exceptions can contain host data. Report only an SDK-defined description.
internal inline fun runMaxSafely(message: String, block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        MaxLogger.w(message)
    }
}

private data class MaxLogSettings(
    val enabled: Boolean = true,
    val debugEnabled: Boolean = true,
    val releaseEnabled: Boolean = false,
    val buildMode: MaxLogBuildMode? = null,
    val minLevel: MaxLogLevel = MaxLogLevel.Verbose,
    val sink: MaxLogSink? = null,
)

internal class MaxLogDispatcher(
    private val detectBuildMode: () -> MaxLogBuildMode = ::maxLogBuildMode,
    private val platform: (MaxLogLevel, String, String) -> Unit,
) {
    private val settings = MutableStateFlow(MaxLogSettings())
    var enabled: Boolean
        get() = settings.value.enabled
        set(value) { settings.update { it.copy(enabled = value) } }
    var debugEnabled: Boolean
        get() = settings.value.debugEnabled
        set(value) { settings.update { it.copy(debugEnabled = value) } }
    var releaseEnabled: Boolean
        get() = settings.value.releaseEnabled
        set(value) { settings.update { it.copy(releaseEnabled = value) } }
    var buildMode: MaxLogBuildMode?
        get() = settings.value.buildMode
        set(value) { settings.update { it.copy(buildMode = value) } }
    var minLevel: MaxLogLevel
        get() = settings.value.minLevel
        set(value) { settings.update { it.copy(minLevel = value) } }
    var sink: MaxLogSink?
        get() = settings.value.sink
        set(value) { settings.update { it.copy(sink = value) } }

    fun log(level: MaxLogLevel, message: String, throwable: Throwable? = null) {
        val current = settings.value
        if (!current.enabled || level < current.minLevel) return
        val mode = current.buildMode ?: detectBuildMode()
        if (mode == MaxLogBuildMode.Debug && !current.debugEnabled ||
            mode == MaxLogBuildMode.Release && !current.releaseEnabled) return
        val destination = current.sink
        try {
            if (destination != null) {
                destination.log(level, MaxLogger.TAG, message, throwable)
            } else {
                platform(level, MaxLogger.TAG, message.forPlatformLog())
            }
        } catch (_: Throwable) {
            // Never bypass the host's redaction policy or recurse through a failing destination.
        }
    }
}

// Suppress the whole message so quoted, nested and multi-value fields cannot leak partially.
private val sensitiveLogContent = Regex(
    """(?:sdk[-_ ]?key|ad[-_ ]?unit[-_ ]?ids?|user[-_ ]?id(?:entifier)?|segments|custom[-_ ]?data|""" +
        """testDevice(?:Advertising|Hashed)Ids|advertising[-_ ]?id|idfa|gaid|password|token|authorization)["']?\s*[:=]""" +
        """|ca-app-pub-|\b[0-9a-f]{16,}\b|\b[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\b""",
    RegexOption.IGNORE_CASE,
)

private fun String.forPlatformLog(): String =
    if (contains('\n') || contains('\r') || sensitiveLogContent.containsMatchIn(this)) "[redacted]" else this
