package dev.garbage.max.cmp

/** Restore singleton settings only if a setter or the initial native handoff rejects the attempt. */
internal inline fun initializeWithNativeSettings(
    config: MaxConfiguration,
    previousPublisher: String?,
    previousMuted: Boolean,
    previousVerbose: Boolean,
    setPublisher: (String?) -> Unit,
    setMuted: (Boolean) -> Unit,
    setVerbose: (Boolean) -> Unit,
    initialize: () -> Unit,
) {
    try {
        setVerbose(config.verboseLogging)
        setPublisher(config.publisher.userIdentifier)
        setMuted(config.muted)
        initialize()
    } catch (failure: Exception) {
        // One failed restoration must not prevent the other fields from being recovered.
        failure.restoreSetting { setVerbose(previousVerbose) }
        failure.restoreSetting { setPublisher(previousPublisher) }
        failure.restoreSetting { setMuted(previousMuted) }
        throw failure
    }
}

private inline fun Exception.restoreSetting(restore: () -> Unit) {
    try {
        restore()
    } catch (secondary: Exception) {
        if (secondary !== this) addSuppressed(secondary)
    }
}
