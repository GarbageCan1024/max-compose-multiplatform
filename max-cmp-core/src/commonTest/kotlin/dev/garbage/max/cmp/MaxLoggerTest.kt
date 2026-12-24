package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MaxLoggerTest {
    private data class Record(val level: MaxLogLevel, val tag: String, val message: String, val error: Throwable?)

    @Test fun filtersBeforeCallingEitherDestinationAndReplacesPlatformLogging() {
        val platform = mutableListOf<Record>()
        val custom = mutableListOf<Record>()
        val logger = MaxLogDispatcher({ MaxLogBuildMode.Debug }) { level, tag, text -> platform += Record(level, tag, text, null) }
        logger.minLevel = MaxLogLevel.Warn
        logger.sink = MaxLogSink { level, tag, text, error -> custom += Record(level, tag, text, error) }
        logger.log(MaxLogLevel.Info, "filtered")
        logger.log(MaxLogLevel.Warn, "kept")
        assertEquals(listOf("kept"), custom.map { it.message })
        assertTrue(platform.isEmpty())
        logger.sink = null
        logger.log(MaxLogLevel.Error, "platform")
        assertEquals(listOf(Record(MaxLogLevel.Error, "MaxCMP", "platform", null)), platform)
    }

    @Test fun failingSinkNeverLeaksOriginalMessageOrEitherExceptionToPlatform() {
        val platform = mutableListOf<String>()
        val logger = MaxLogDispatcher({ MaxLogBuildMode.Debug }) { _, _, text -> platform += text }
        val custom = mutableListOf<Record>()
        val original = IllegalArgumentException("private host context")
        logger.sink = MaxLogSink { level, tag, message, error ->
            custom += Record(level, tag, message, error)
            throw IllegalStateException("private sink context")
        }
        logger.log(MaxLogLevel.Warn, "userIdentifier=private", original)
        assertEquals("userIdentifier=private", custom.single().message)
        assertSame(original, custom.single().error)
        assertTrue(platform.isEmpty())
    }

    @Test fun platformSuppressesSensitiveMessagesAndOmitsExceptionDetailsInBothModes() {
        val inputs = listOf(
            "MaxConfiguration(sdkKey=example, muted=false)",
            """{"userIdentifier": "private"}""",
            "segments={1=[10, 20]}",
            "ad_unit_id = private",
            "Authorization: Bearer private",
            "testDeviceHashedIds=[one, two]",
            "ca-app-pub-placeholder",
            "00000000-0000-0000-0000-000000000000",
            "0123456789abcdef",
            "one\nprivate",
        )
        for (mode in MaxLogBuildMode.entries) {
            val platform = mutableListOf<String>()
            val logger = MaxLogDispatcher({ mode }) { _, _, text -> platform += text }
            logger.releaseEnabled = true
            inputs.forEach { logger.log(MaxLogLevel.Info, it) }
            assertEquals(List(inputs.size) { "[redacted]" }, platform)
            logger.log(MaxLogLevel.Warn, "Callback failed.", IllegalStateException("private"))
            assertEquals("Callback failed.", platform.last())
        }
    }

    @Test fun modeSwitchesAndMasterSwitchGateBothDestinationsForEveryLevel() {
        for (mode in MaxLogBuildMode.entries) {
            for (enabled in listOf(false, true)) {
                for (debug in listOf(false, true)) {
                    for (release in listOf(false, true)) {
                        val platform = mutableListOf<Record>()
                        val custom = mutableListOf<Record>()
                        val logger = MaxLogDispatcher({ mode }) { level, tag, text -> platform += Record(level, tag, text, null) }
                        logger.enabled = enabled
                        logger.debugEnabled = debug
                        logger.releaseEnabled = release
                        val expected = if (enabled && (if (mode == MaxLogBuildMode.Debug) debug else release)) MaxLogLevel.entries.size else 0
                        MaxLogLevel.entries.forEach { logger.log(it, "platform") }
                        logger.sink = MaxLogSink { level, tag, text, error -> custom += Record(level, tag, text, error) }
                        MaxLogLevel.entries.forEach { logger.log(it, "sink") }
                        assertEquals(expected, platform.size)
                        assertEquals(expected, custom.size)
                        assertTrue((platform + custom).all { it.tag == "MaxCMP" })
                    }
                }
            }
        }
    }

    @Test fun defaultsEnableDebugAndDisableReleaseAndOverrideCanReturnToAutomatic() {
        var detected = MaxLogBuildMode.Debug
        val output = mutableListOf<String>()
        val logger = MaxLogDispatcher({ detected }) { _, _, text -> output += text }
        logger.log(MaxLogLevel.Info, "debug")
        detected = MaxLogBuildMode.Release
        logger.log(MaxLogLevel.Error, "release suppressed")
        logger.buildMode = MaxLogBuildMode.Debug
        logger.log(MaxLogLevel.Info, "forced debug")
        logger.buildMode = null
        logger.log(MaxLogLevel.Error, "automatic release suppressed")
        logger.releaseEnabled = true
        logger.minLevel = MaxLogLevel.Warn
        logger.log(MaxLogLevel.Debug, "below level")
        logger.log(MaxLogLevel.Warn, "release opted in")
        logger.enabled = false
        logger.log(MaxLogLevel.Error, "all disabled")
        logger.enabled = true
        logger.log(MaxLogLevel.Error, "enabled again")
        assertEquals(listOf("debug", "forced debug", "release opted in", "enabled again"), output)
    }

    @Test fun disabledLoggingNeverCallsAFailingSink() {
        var sinkCalls = 0
        var platformCalls = 0
        val logger = MaxLogDispatcher({ MaxLogBuildMode.Debug }) { _, _, _ -> platformCalls++ }
        logger.sink = MaxLogSink { _, _, _, _ -> sinkCalls++; error("sink") }
        logger.enabled = false
        logger.log(MaxLogLevel.Error, "master off")
        logger.enabled = true
        logger.debugEnabled = false
        logger.log(MaxLogLevel.Error, "debug off")
        logger.buildMode = MaxLogBuildMode.Release
        logger.log(MaxLogLevel.Error, "release off")
        assertEquals(0, sinkCalls)
        assertEquals(0, platformCalls)
        logger.releaseEnabled = true
        logger.log(MaxLogLevel.Error, "enabled")
        assertEquals(1, sinkCalls)
        assertEquals(0, platformCalls)
    }

    private fun withLogSink(test: (List<Record>) -> Unit) {
        val previousEnabled = MaxLogger.enabled
        val previousDebug = MaxLogger.debugEnabled
        val previousRelease = MaxLogger.releaseEnabled
        val previousMode = MaxLogger.buildMode
        val previousLevel = MaxLogger.minLevel
        val previousSink = MaxLogger.sink
        val output = mutableListOf<Record>()
        try {
            MaxLogger.sink = MaxLogSink { level, tag, text, error -> output += Record(level, tag, text, error) }
            test(output)
        } finally {
            MaxLogger.enabled = previousEnabled
            MaxLogger.debugEnabled = previousDebug
            MaxLogger.releaseEnabled = previousRelease
            MaxLogger.buildMode = previousMode
            MaxLogger.minLevel = previousLevel
            MaxLogger.sink = previousSink
        }
    }

    @Test fun publicSwitchesControlTheCustomSinkAndKeepTheFixedTag() = withLogSink { output ->
        assertEquals("MaxCMP", MaxLogger.TAG)
        MaxLogger.minLevel = MaxLogLevel.Warn
        MaxLogger.buildMode = MaxLogBuildMode.Release
        MaxLogger.releaseEnabled = true
        MaxLogger.enabled = false
        MaxLogger.e("master off")
        MaxLogger.enabled = true
        MaxLogger.d("below minimum")
        MaxLogger.w("release enabled")
        MaxLogger.releaseEnabled = false
        MaxLogger.e("release off")
        MaxLogger.buildMode = MaxLogBuildMode.Debug
        MaxLogger.debugEnabled = false
        MaxLogger.e("debug off")
        MaxLogger.debugEnabled = true
        MaxLogger.e("debug enabled")
        assertEquals(listOf("release enabled", "debug enabled"), output.map { it.message })
        assertTrue(output.all { it.tag == "MaxCMP" })
    }

    @Test fun callbackFailureIsIsolatedAndRespectsLoggingSwitches() = withLogSink { output ->
        val failure = IllegalStateException("listener")
        val message = "Banner event listener failed."
        MaxLogger.enabled = true
        MaxLogger.minLevel = MaxLogLevel.Warn
        MaxLogger.buildMode = MaxLogBuildMode.Release
        MaxLogger.releaseEnabled = false
        runMaxSafely(message) { throw failure }
        assertTrue(output.isEmpty())
        MaxLogger.releaseEnabled = true
        runMaxSafely(message) { throw failure }
        var continued = false
        runMaxSafely(message) { continued = true }
        assertTrue(continued)
        assertEquals(Record(MaxLogLevel.Warn, "MaxCMP", message, null), output.single())
    }

    @Test fun unavailablePlatformLoggingCannotBreakSdkCleanup() {
        val attempts = mutableListOf<String>()
        val logger = MaxLogDispatcher({ MaxLogBuildMode.Debug }) { _, _, message ->
            attempts += message
            error("platform logging unavailable")
        }
        logger.log(MaxLogLevel.Error, "cleanup continues")
        assertEquals(listOf("cleanup continues"), attempts)
    }
}
