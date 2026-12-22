package dev.garbage.max.cmp

/** Snapshot the native values, including URLs and geography supplied by the host. */
internal data class MaxManagedConsentSettings<Url, Geography>(
    val enabled: Boolean,
    val privacyPolicy: Url?,
    val termsOfService: Url?,
    val showTermsInGdpr: Boolean,
    val geography: Geography,
)

/** MAX keeps these settings on a singleton even when a synchronous startup attempt fails. */
internal inline fun <Url, Geography> initializeWithManagedConsent(
    flow: MaxManagedConsent?,
    url: (String) -> Url,
    defaultGeography: Geography,
    gdprGeography: Geography,
    read: () -> MaxManagedConsentSettings<Url, Geography>,
    write: (MaxManagedConsentSettings<Url, Geography>) -> Unit,
    initialize: () -> Unit,
) {
    if (flow == null) {
        initialize()
        return
    }
    val requested = MaxManagedConsentSettings(
        enabled = true,
        privacyPolicy = url(flow.privacyPolicyUrl),
        termsOfService = flow.termsOfServiceUrl?.let(url),
        showTermsInGdpr = flow.showTermsInGdpr,
        geography = if (flow.forceGdprForTesting) gdprGeography else defaultGeography,
    )
    val previous = read()
    try {
        write(requested)
        initialize()
    } catch (failure: Exception) {
        try {
            write(previous)
        } catch (restoreFailure: Exception) {
            failure.addSuppressed(restoreFailure)
        }
        throw failure
    }
}
