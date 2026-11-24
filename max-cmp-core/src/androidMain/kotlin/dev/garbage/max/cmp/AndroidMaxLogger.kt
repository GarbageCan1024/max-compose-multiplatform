package dev.garbage.max.cmp

import android.util.Log
import android.content.pm.ApplicationInfo
import kotlin.concurrent.Volatile

internal actual object MaxPlatformLogger {
    actual fun log(level: MaxLogLevel, tag: String, message: String, throwable: Throwable?) {
        val priority = when (level) {
            MaxLogLevel.Verbose -> Log.VERBOSE
            MaxLogLevel.Debug -> Log.DEBUG
            MaxLogLevel.Info -> Log.INFO
            MaxLogLevel.Warn -> Log.WARN
            MaxLogLevel.Error -> Log.ERROR
        }
        Log.println(priority, tag, message + (throwable?.let { "\n" + Log.getStackTraceString(it) } ?: ""))
    }
}


// Copy only the host build flag; logging never retains the Application or initializes MAX.
@Volatile private var installedBuildMode = MaxLogBuildMode.Release

internal fun installMaxLogBuildMode(info: ApplicationInfo) {
    installedBuildMode = if (info.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) MaxLogBuildMode.Debug else MaxLogBuildMode.Release
}

internal actual fun maxLogBuildMode(): MaxLogBuildMode = installedBuildMode
