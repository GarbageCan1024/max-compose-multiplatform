package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals

class IosMaxLoggerTest {
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    @Test fun automaticModeUsesTheLinkedNativeBinary() {
        val expected = if (kotlin.native.Platform.isDebugBinary) MaxLogBuildMode.Debug else MaxLogBuildMode.Release
        assertEquals(expected, maxLogBuildMode())
    }

    @Test fun platformLogTreatsHostTextAndExceptionsAsLiteralStrings() {
        // Exercises the real Foundation call: malformed varargs crash the process rather than throw.
        MaxPlatformLogger.log(MaxLogLevel.Info, "MaxCMP-test", "100% %@ %s %n 中文", null)
        MaxPlatformLogger.log(MaxLogLevel.Warn, "MaxCMP-test", "callback", IllegalStateException("50% %@"))
    }
}
