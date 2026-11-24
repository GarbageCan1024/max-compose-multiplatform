package dev.garbage.max.cmp

/** MAX codes are shared across Android and iOS. Preserve native codes in public diagnostics. */
internal fun MaxAdError.isRetryableLoadFailure(): Boolean = when (kind) {
    MaxAdErrorKind.Timeout -> true
    MaxAdErrorKind.Load -> when (platformCode) {
        null, // Wrapper failure while starting a request, without a native error code.
        -1L, // Unexpected internal SDK state.
        -1000L, -1001L, -1009L, // Network error, network timeout, offline.
        -5201L, -5209L -> true // Invalid internal load state or adapter internal error.
        else -> false // No fill, aggregate no fill, invalid unit, missing host, unknown errors.
    }
    else -> false
}
