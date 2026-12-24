package dev.garbage.max.cmp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Severity in ascending order for [MaxLogger.minLevel]. */
public enum class MaxLogLevel { Verbose, Debug, Info, Warn, Error }

/** Selects the [MaxLogger.debugEnabled] or [MaxLogger.releaseEnabled] switch. */
public enum class MaxLogBuildMode { Debug, Release }

/** Receives enabled wrapper diagnostics at or above the minimum level instead of the platform log. */
public fun interface MaxLogSink {
    /** Runs on the logging thread. Avoid blocking or logging sensitive data. */
    public fun log(level: MaxLogLevel, tag: String, message: String, throwable: Throwable?)
}

/**
 * Controls wrapper diagnostics independently of [MaxConfiguration.verboseLogging] and ad
 * events. Debug output is enabled by default and release output is disabled. Settings
 * are thread-safe. Each call uses a snapshot of the settings at the time of logging.
 *
 * This configuration captures warnings and errors in both build modes.
 *
 * ```kotlin
 * MaxLogger.enabled = true
 * MaxLogger.debugEnabled = true
 * MaxLogger.releaseEnabled = true
 * MaxLogger.minLevel = MaxLogLevel.Warn
 * ```
 */
public object MaxLogger {
    public const val TAG: String = "MaxCMP"
    private val dispatcher = MaxLogDispatcher(platform = ::logToMaxPlatform)

    /** Master switch for platform output, custom sinks and their fallback logging. Default true. */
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
    /** Replaces the platform destination. A throwing sink falls back to the platform log. */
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

internal expect fun logToMaxPlatform(level: MaxLogLevel, tag: String, message: String, throwable: Throwable?)

internal expect fun maxLogBuildMode(): MaxLogBuildMode

// A synchronous listener or cleanup failure must not interrupt the remaining lifecycle work.
internal inline fun runMaxSafely(message: String, block: () -> Unit) {
    try {
        block()
    } catch (failure: Throwable) {
        MaxLogger.w(message, failure)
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
    private val platform: (MaxLogLevel, String, String, Throwable?) -> Unit,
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
        if (destination != null) {
            try {
                destination.log(level, MaxLogger.TAG, message, throwable)
                return
            } catch (failure: Throwable) {
                // Do not dispatch through the failing sink recursively.
                writePlatform(MaxLogLevel.Error, "Log sink failed; using the platform log.", failure)
            }
        }
        writePlatform(level, message, throwable)
    }

    private fun writePlatform(level: MaxLogLevel, message: String, throwable: Throwable?) {
        try {
            platform(level, MaxLogger.TAG, message, throwable)
        } catch (_: Throwable) {
            // The platform log is the last fallback. Logging its failure could recurse.
        }
    }
}
