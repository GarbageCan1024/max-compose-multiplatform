@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.garbage.max.cmp

import platform.Foundation.NSLog

internal actual object MaxPlatformLogger {
    actual fun log(level: MaxLogLevel, tag: String, message: String, throwable: Throwable?) {
        val rendered = "$tag [$level] $message" + (throwable?.let { "\n" + it.stackTraceToString() } ?: "")
        // Kotlin strings cannot be passed as Objective-C object arguments through C varargs.
        // Escape the format introducer and use only the typed NSString format parameter.
        NSLog(rendered.replace("%", "%%"))
    }
}


@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
internal actual fun maxLogBuildMode(): MaxLogBuildMode =
    if (kotlin.native.Platform.isDebugBinary) MaxLogBuildMode.Debug else MaxLogBuildMode.Release
