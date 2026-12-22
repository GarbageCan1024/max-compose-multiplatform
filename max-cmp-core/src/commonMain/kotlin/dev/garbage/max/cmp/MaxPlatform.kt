package dev.garbage.max.cmp

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal expect fun maxPlatform(): MaxPlatform

internal interface MaxPlatform {
    val foreground: Flow<Boolean> get() = emptyFlow()
    val hasPresentationHost: Boolean
    fun start(config: MaxConfiguration, options: MaxStartupOptions, onReady: (MaxInitializationState.Ready) -> Unit)
    val sdkVersion: String
    fun showMediationDebugger()
    fun showCreativeDebugger()
    fun managedPrivacyOptionsAvailable(): Boolean
    fun showManagedPrivacyOptions(completed: (MaxAdError?) -> Unit)
    fun mediatedNetworks(): List<MaxMediatedNetwork>
    fun setPublisherId(id: String?)
    /** Null means MAX has no stored choice for this field. */
    fun privacySnapshot(): MaxPrivacy = MaxPrivacy()
    fun setPrivacy(privacy: MaxPrivacy)
    fun setMuted(muted: Boolean)
    fun consentState(): MaxConsentState
    fun validateConsentConfiguration(config: MaxConsentConfiguration): MaxAdError? = null
    fun updateConsent(config: MaxConsentConfiguration, completed: (MaxAdError?) -> Unit)
    fun presentConsentForm(completed: (MaxAdError?) -> Unit)
    val consentInfoRequiresHost: Boolean get() = true
    val trackingPromptAvailable: Boolean get() = true
    val trackingForeground: Boolean get() = hasPresentationHost
    fun showPrivacyOptions(completed: (MaxAdError?) -> Unit)
    fun resetConsent()
    fun trackingAuthorization(): MaxTrackingAuthorization
    fun requestTrackingAuthorization(completed: (MaxTrackingAuthorization) -> Unit)
    fun fullscreen(
        format: MaxFormat,
        unitId: String,
        placement: MaxPlacement,
        onEvent: (MaxAdEvent) -> Unit,
        onRequest: (String) -> Unit,
        onReloadExpired: (MaxAdInfo) -> Unit,
    ): MaxFullScreenDriver
    fun adUnitId(ids: MaxAdUnitIds): String
}

internal interface MaxFullScreenDriver {
    val isReady: Boolean
    /** Null when the native presentation state is unavailable. */
    val isShowing: Boolean? get() = null
    suspend fun load()
    fun show(): Boolean
    fun show(options: MaxFullScreenShowOptions): Boolean = show()
    fun close()
}
