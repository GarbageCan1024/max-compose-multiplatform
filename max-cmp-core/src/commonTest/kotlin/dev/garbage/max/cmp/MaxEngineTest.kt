package dev.garbage.max.cmp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class MaxEngineTest {
    @Test
    fun initializesOnceAndRejectsAConflictingConfiguration() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val first = async { engine.initialize(config) }
        val second = async { engine.initialize(config) }
        runCurrent()

        assertEquals(1, platform.starts)
        assertTrue(platform.privacyApplied)
        assertFalse(engine.canLoad)
        val conflict = engine.initialize(MaxConfiguration("other"))
        assertEquals(MaxAdErrorKind.Configuration, assertIs<MaxInitializationState.Failed>(conflict).error.kind)

        platform.ready()
        assertEquals(first.await(), second.await())
        assertTrue(engine.canLoad)
    }

    @Test
    fun consentGatesInitializationAndCanBeRetried() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val config = config.copy(consent = MaxConsentConfiguration(MaxConsentMode.GatherBeforeInitialize))
        val blocked = engine.initialize(config)
        assertIs<MaxInitializationState.Failed>(blocked)
        assertEquals(0, platform.starts)
        assertFalse(engine.canLoad)

        platform.consentAllowed = true
        val allowed = async { engine.initialize(config) }
        runCurrent()
        assertEquals(1, platform.starts)
        platform.ready()
        assertIs<MaxInitializationState.Ready>(allowed.await())
        assertTrue(engine.canLoad)

        platform.consentAllowed = false
        engine.refreshConsent(config.consent, present = false)
        assertFalse(engine.canLoad)
    }

    @Test
    fun waitsForInitializingAdaptersUpToTheConfiguredLimit() = runTest {
        val platform = FakePlatform()
        platform.networks = listOf(MaxMediatedNetwork("network", "adapter", "1", "2", MaxAdapterStatus.Initializing))
        val engine = engine(platform)
        val start = async { engine.initialize(config.copy(adapterStartupWait = 1.seconds)) }
        runCurrent()
        platform.ready()
        runCurrent()
        assertIs<MaxAdapterStartup.Waiting>(engine.adapterStartup.value)
        assertFalse(engine.canLoad)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertIs<MaxInitializationState.Ready>(start.await())
        assertTrue(assertIs<MaxAdapterStartup.Finished>(engine.adapterStartup.value).timedOut)
    }

    @Test
    fun revokingConsentDiscardsAnAlreadyPreloadedAd() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true }
        val engine = engine(platform)
        val consent = MaxConsentConfiguration(MaxConsentMode.GatherBeforeInitialize)
        val start = async { engine.initialize(config.copy(consent = consent)) }
        runCurrent()
        platform.ready()
        start.await()

        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val loading = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        assertIs<MaxLoadState.Ready>(loading.await())
        platform.consentAllowed = false
        engine.refreshConsent(consent, present = false)
        assertIs<MaxLoadState.Idle>(ad.state.value)
        assertTrue(driver.closed)
        ad.close()
    }

    @Test
    fun reusesThisLaunchsSuccessfulConsentRefresh() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true }
        val engine = engine(platform)
        val consent = MaxConsentConfiguration()
        engine.refreshConsent(consent, present = true)
        val start = async { engine.initialize(config.copy(consent = consent)) }
        runCurrent()
        assertEquals(1, platform.updates)
        platform.ready()
        assertIs<MaxInitializationState.Ready>(start.await())
    }

    @Test
    fun storedConsentStartsMaxOnlyAfterRequestAndReconcilesLiveUpdate() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true; holdConsent = true }
        val engine = engine(platform)
        val options = MaxStartupOptions(adUnits = listOf(placement.adUnitIds), startFromStoredConsent = true)
        val start = async { engine.initialize(config.copy(consent = MaxConsentConfiguration()), options) }
        runCurrent()
        assertEquals(1, platform.updates)
        assertEquals(1, platform.starts)
        assertEquals(options, platform.startupOptions)
        platform.ready()
        start.await()
        assertTrue(engine.canLoad)

        platform.consentAllowed = false
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
        assertFalse(engine.canLoad)
    }

    @Test
    fun maxManagedConsentUsesItsOwnPrivacyEntryAndStrictTestAdmission() = runTest {
        val platform = FakePlatform().apply { testModeEnabled = false }
        val engine = engine(platform)
        val options = MaxStartupOptions(
            managedConsent = MaxManagedConsent("https://example.com/privacy"),
            requireTestMode = true,
        )
        val start = async { engine.initialize(config, options) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(start.await())
        assertFalse(engine.canLoad)
        assertEquals(0, platform.updates)
        assertTrue(engine.privacyOptionsAvailable.value)
        engine.showPrivacyOptions()
        assertEquals(1, platform.managedPrivacyShows)
    }

    @Test
    fun tracksLateAdapterUpdatesAfterAdAdmissionStarts() = runTest {
        val platform = FakePlatform()
        val initial = MaxMediatedNetwork("network", "adapter", null, null, MaxAdapterStatus.Initializing)
        platform.networks = listOf(initial)
        val engine = engine(platform)
        val start = async { engine.initialize(config.copy(adapterStartupWait = 1.seconds)) }
        runCurrent()
        platform.ready()
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        start.await()
        assertTrue(engine.canLoad)
        val ready = initial.copy(initializationStatus = MaxAdapterStatus.Initialized)
        platform.networks = listOf(ready)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(listOf(ready), assertIs<MaxAdapterStartup.Finished>(engine.adapterStartup.value).networks)
    }

    @Test
    fun adoptsMaxReplacementAndDeliversLatePaidCallbackOnlyOnce() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val events = mutableListOf<MaxAdEvent>()
        val delivered = mutableListOf<MaxAdEvent.Paid>()
        val listener = engine.addRevenueListener { delivered += it }
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(), onEvent = events::add)
        val loading = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        loading.await()
        val replacement = info.copy(creativeId = "new-creative")
        driver.reloadExpired(replacement)
        runCurrent()
        assertEquals(MaxLoadState.Ready(replacement), ad.state.value)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Expired>().size)

        driver.pay()
        runCurrent()
        assertTrue(delivered.isEmpty())
        val display = async { ad.show() }
        runCurrent()
        driver.dismiss()
        display.await()
        ad.close()
        driver.pay()
        driver.pay()
        runCurrent()
        assertEquals(1, delivered.size)
        listener.close()
        engine.emit(delivered.single())
        assertEquals(1, delivered.size)
    }

    @Test
    fun publisherChangesDiscardCachedAdsAndKeepStartupSegments() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val segments = mapOf(1 to listOf(2))
        val start = async { engine.initialize(config.copy(publisher = MaxPublisherInfo("before", segments))) }
        runCurrent()
        platform.ready()
        start.await()

        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        val loading = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        loading.await()
        engine.updatePublisherId("before")
        assertFalse(driver.closed)
        engine.updatePublisherId("after")
        assertTrue(driver.closed)
        assertIs<MaxLoadState.Idle>(ad.state.value)
        assertEquals(MaxPublisherInfo("after", segments), engine.publisherInfo.value)
        ad.close()
    }

    @Test
    fun blocksAppOpenAfterAdClickAndExplainsOtherReturns() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val appOpen = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
        assertIs<MaxAppOpenReturn.NoBackgroundSession>(appOpen.evaluateReturn { true })
        appOpen.setSkipAfterAdClick(true)
        engine.emit(MaxAdEvent.Clicked("banner", info))
        appOpen.onBackground()
        assertIs<MaxAppOpenReturn.ReturnedFromAdClick>(appOpen.evaluateReturn { true })
        appOpen.onBackground()
        appOpen.setBlocked(true)
        assertIs<MaxAppOpenReturn.Blocked>(appOpen.evaluateReturn { true })
        appOpen.onBackground()
        appOpen.setBlocked(false)
        assertIs<MaxAppOpenReturn.NoAdLoaded>(appOpen.evaluateReturn { true })
        ad.close()
    }

    @Test
    fun sharesPreloadRetriesAndIgnoresAnOldDriver() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val events = mutableListOf<MaxAdEvent>()
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(attempts = 2), onEvent = events::add)
        val first = async { ad.load() }
        val second = async { ad.load() }
        runCurrent()

        assertEquals(1, platform.drivers.size)
        val old = platform.drivers.single()
        old.fail()
        runCurrent()
        advanceTimeBy(2.seconds)
        runCurrent()

        assertTrue(old.closed)
        assertEquals(2, platform.drivers.size)
        old.loaded()
        runCurrent()
        assertFalse(first.isCompleted)
        platform.drivers.last().loaded()
        assertIs<MaxLoadState.Ready>(first.await())
        assertIs<MaxLoadState.Ready>(second.await())
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Loaded>().size)

        ad.close()
        assertIs<MaxLoadState.Closed>(ad.state.value)
    }

    @Test
    fun timesOutPreloadAndRejectsLateCallback() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(loadTimeout = 1.seconds)) {}
        val result = async { ad.load() }
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxLoadState.Failed>(result.await()).error.kind)
        platform.drivers.single().loaded()
        runCurrent()
        assertIs<MaxLoadState.Failed>(ad.state.value)
        ad.close()
    }

    @Test
    fun excludesConcurrentPresentationAndDeliversOneReward() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val events = mutableListOf<MaxAdEvent>()
        val rewarded = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(), onEvent = events::add)
        val interstitial = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val loading = async { rewarded.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        assertIs<MaxLoadState.Ready>(loading.await())

        platform.host = false
        assertEquals(MaxAdErrorKind.NoHost, assertIs<MaxShowResult.Unavailable>(rewarded.show()).error.kind)
        platform.host = true
        val showing = async { rewarded.show() }
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, assertIs<MaxShowResult.Unavailable>(interstitial.show()).error.kind)

        rewarded.close()
        assertFalse(driver.closed)
        driver.reward()
        driver.reward()
        driver.pay()
        driver.dismiss()
        val result = assertIs<MaxShowResult.Dismissed>(showing.await())
        assertEquals(MaxReward(2, "coin"), result.reward)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.RewardEarned>().size)
        assertTrue(driver.closed)
        assertIs<MaxLoadState.Closed>(rewarded.state.value)
        interstitial.close()
    }

    @Test
    fun representsRevenueInUsdMicrosWithoutInventingMissingValues() {
        assertEquals(MaxAdValue(2_500, MaxRevenuePrecision.PublisherProvided), maxRevenue(0.0025, "publisher_defined"))
        assertEquals(null, maxRevenue(-1.0, ""))
        assertEquals(null, maxRevenue(Double.NaN, "exact"))
        assertEquals(null, maxRevenue(0.0, ""))
        assertEquals(MaxRevenuePrecision.Undefined, maxRevenue(0.0, "undefined")?.precision)
        assertEquals(0.00000012, maxRevenue(0.00000012, "estimated")?.amountUsd)
    }

    @Test
    fun requestOverridesBackoffShowOptionsAndTelemetryShareTheSameController() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val trace = mutableListOf<MaxLoadTelemetry>()
        backgroundScope.launch { engine.loadTelemetry.collect { trace += it } }
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement,
            MaxPreloadPolicy(attempts = 3, retryDelay = 1.seconds), MaxRetryBackoff(maximumDelay = 3.seconds)) {}
        val request = async { ad.load(MaxFullScreenRequest(networkExtras = mapOf("key" to "value"), tag = "test")) }
        runCurrent()
        assertEquals("value", platform.driverPlacements.single().networkExtras["key"])
        platform.drivers.last().fail()
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(2, platform.drivers.size)
        platform.drivers.last().fail()
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(2, platform.drivers.size)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(3, platform.drivers.size)
        platform.drivers.last().loaded()
        assertIs<MaxLoadState.Ready>(request.await())
        assertTrue(ad.availability().isReady)

        val options = MaxFullScreenShowOptions(customData = "nonce", muted = true)
        val showing = async { ad.show(options) }
        runCurrent()
        assertEquals(options, platform.drivers.last().showOptions)
        assertTrue(platform.muted)
        platform.drivers.last().dismiss()
        assertIs<MaxShowResult.Dismissed>(showing.await())
        assertFalse(platform.muted)
        runCurrent()
        val starts = trace.filterIsInstance<MaxLoadTelemetry.Started>()
        assertEquals(listOf(1, 2, 3), starts.map { it.request.attempt })
        assertTrue(starts.all { it.request.tag == "test" })
        val finished = trace.filterIsInstance<MaxLoadTelemetry.Finished>()
        assertEquals(starts.map { it.request.id }, finished.map { it.request.id })
        assertEquals(-1000L, assertIs<MaxLoadResult.Failed>(finished.first().result).error.platformCode)
        ad.close()
    }

    @Test
    fun validatesUmpBeforeStoredConsentAndCoalescesRuntimeInvalidation() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val phases = mutableListOf<MaxInitializationPhase>()
        val hooks = MaxStartupOptions(startFromStoredConsent = true,
            initializationHooks = listOf(MaxInitializationHook { phases += it }))
        platform.consentAllowed = true
        platform.consentValidationError = MaxAdError(MaxAdErrorKind.Configuration, "Incorrect App ID")
        val rejected = engine.initialize(config.copy(consent = MaxConsentConfiguration()), hooks)
        assertIs<MaxInitializationState.Failed>(rejected)
        assertEquals(0, platform.updates)
        assertEquals(0, platform.starts)
        assertEquals(listOf(MaxInitializationPhase.BeforeConsent), phases)
        platform.consentValidationError = null
        val pending = async { engine.initialize(config, hooks) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(pending.await())
        assertEquals(listOf(MaxInitializationPhase.BeforeConsent, MaxInitializationPhase.BeforeSdk,
            MaxInitializationPhase.AfterSdk), phases)
        val oldRevision = engine.inventoryRevision.value
        val result = engine.updateRequestSettings(MaxRequestSettings(
            privacy = MaxPrivacy(doNotSell = true), publisher = MaxPublisherIdUpdate("publisher"), muted = true,
        ))
        assertEquals(MaxRequestSettingsResult.Applied(true), result)
        assertEquals(oldRevision + 1, engine.inventoryRevision.value)
        assertEquals("publisher", engine.publisherInfo.value.userIdentifier)
        assertTrue(platform.muted)
    }

    @Test
    fun appOpenLifecyclePreloadsOnReturnWithoutOpeningUntilHostAllowsIt() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val appOpen = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = kotlin.time.Duration.ZERO))
        val foreground = MutableStateFlow(true)
        appOpen.start(backgroundScope, foreground, preloadOnStart = false) { false }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        foreground.value = false
        runCurrent()
        foreground.value = true
        runCurrent()
        assertEquals(1, platform.drivers.size)
        platform.drivers.single().loaded()
        runCurrent()
        assertTrue(ad.availability().isReady)
        assertEquals(null, platform.drivers.single().showOptions)
        appOpen.stop()
        ad.close()
    }

    @Test
    fun appOpenStartupPreloadsAtFirstTrueEvenWhenReturnReloadIsDisabled() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad)
        val foreground = MutableStateFlow(false)
        val decisions = mutableListOf<MaxAppOpenReturn>()
        backgroundScope.launch { coordinator.returns.collect { decisions += it } }
        coordinator.start(backgroundScope, foreground, reloadOnReturn = false) { true }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        foreground.value = true
        runCurrent()
        assertEquals(1, platform.drivers.size)
        assertTrue(decisions.isEmpty())
        platform.drivers.single().loaded()
        runCurrent()
        assertTrue(ad.availability().isReady)
        coordinator.stop()
        ad.close()
    }

    @Test
    fun rewardedReloadPreservesThePreviousCallbackWithoutWaiting() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val events = mutableListOf<MaxAdEvent>()
        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(reloadAfterDisplay = true),
            onEvent = events::add)
        val load = async { ad.load() }
        runCurrent()
        val first = platform.drivers.single()
        first.loaded()
        assertIs<MaxLoadState.Ready>(load.await())
        val show = async { ad.show() }
        runCurrent()
        first.dismiss()
        assertEquals(null, assertIs<MaxShowResult.Dismissed>(show.await()).reward)
        runCurrent()
        assertFalse(first.closed)
        assertEquals(2, platform.drivers.size)
        first.reward()
        first.reward()
        first.pay()
        runCurrent()
        assertEquals(1, events.count { it is MaxAdEvent.RewardEarned })
        assertTrue(first.closed)
        assertEquals(2, platform.drivers.size)
        ad.close()
    }

    @Test
    fun fullScreenPoolChoosesReadyUnitAndCancelsRemainingLoads() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val first = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val alternate = placement.copy(adUnitIds = MaxAdUnitIds("other-android", "other-ios"))
        val second = engine.fullScreen(MaxFormat.Interstitial, alternate, MaxPreloadPolicy()) {}
        val stream = mutableListOf<MaxLoadTelemetry>()
        backgroundScope.launch { engine.loadTelemetry.collect { stream += it } }
        val pool = MaxFullScreenPool(listOf(first, second))
        val preload = async { pool.preload() }
        runCurrent()
        platform.drivers[1].loaded()
        runCurrent()
        assertEquals(1, pool.availability().cachedAds)
        val show = async { pool.show() }
        runCurrent()
        assertTrue(platform.drivers[1].showOptions != null)
        assertEquals(null, platform.drivers[0].showOptions)
        platform.drivers[1].dismiss()
        assertIs<MaxShowResult.Dismissed>(show.await())
        pool.cancelPreload()
        assertEquals(MaxLoadState.Idle, preload.await().first())
        runCurrent()
        val finished = stream.filterIsInstance<MaxLoadTelemetry.Finished>()
        assertEquals("other-android", finished.single { it.result == MaxLoadResult.Loaded }.request.adUnitId)
        assertEquals(info, finished.single { it.result == MaxLoadResult.Loaded }.ad)
        assertTrue(finished.any { it.result == MaxLoadResult.Cancelled })
        pool.close()
    }

    @Test
    fun suspendingInitializationHookRunsAfterReadinessAndCanUseTheSdk() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val reached = mutableListOf<MaxInitializationPhase>()
        val options = MaxStartupOptions(suspendingInitializationHooks = listOf(MaxSuspendingInitializationHook { phase, received ->
            assertEquals(config, received)
            reached += phase
            if (phase == MaxInitializationPhase.AfterSdk) {
                assertIs<MaxInitializationState.Ready>(engine.initialize(config, MaxStartupOptions()))
                assertTrue(engine.canLoad)
                kotlinx.coroutines.delay(1.seconds)
            }
        }))
        val initializing = async { engine.initialize(config, options) }
        runCurrent()
        platform.ready()
        runCurrent()
        assertIs<MaxInitializationState.Ready>(engine.state.value)
        assertFalse(initializing.isCompleted)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertIs<MaxInitializationState.Ready>(initializing.await())
        assertEquals(listOf(MaxInitializationPhase.BeforeSdk, MaxInitializationPhase.AfterSdk), reached)
    }

    @Test
    fun firstForegroundWaitsForAdPermission() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad)
        coordinator.start(backgroundScope, MutableStateFlow(true), reloadOnReturn = false) { false }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        val initialized = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(initialized.await())
        runCurrent()
        assertEquals(1, platform.drivers.size)
        platform.drivers.single().loaded()
        runCurrent()
        assertTrue(ad.availability().isReady)
        coordinator.stop()
        ad.close()
    }

    @Test
    fun automaticReloadPreservesLatePaidCallbackFromPreviousPresentation() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val events = mutableListOf<MaxAdEvent>()
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(reloadAfterDisplay = true),
            onEvent = events::add)
        val load = async { ad.load() }
        runCurrent()
        val first = platform.drivers.single()
        first.loaded()
        assertIs<MaxLoadState.Ready>(load.await())
        val show = async { ad.show() }
        runCurrent()
        first.dismiss()
        assertIs<MaxShowResult.Dismissed>(show.await())
        runCurrent()
        assertEquals(2, platform.drivers.size)
        assertFalse(first.closed)
        first.pay()
        first.pay()
        runCurrent()
        assertEquals(1, events.count { it is MaxAdEvent.Paid })
        assertTrue(first.closed)
        assertEquals(2, platform.drivers.size)
        ad.close()
    }

    private fun TestScope.engine(platform: FakePlatform): MaxEngine =
        MaxEngine({ platform }, StandardTestDispatcher(testScheduler), testScheduler.timeSource)

    private suspend fun TestScope.readyEngine(platform: FakePlatform): MaxEngine {
        val engine = engine(platform)
        val result = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        result.await()
        return engine
    }

    @Test
    fun appOpenSettlesAndStartsCooldownAfterBackgroundDuringPresentation() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
        val reports = mutableListOf<MaxAppOpenReturnReport>()
        backgroundScope.launch { coordinator.returnReports.collect { reports += it } }
        coordinator.start(backgroundScope, MaxAppOpenLifecycleOptions(reloadOnReturn = false)) { true }
        platform.foreground.value = true
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        runCurrent()

        platform.foreground.value = false
        runCurrent()
        platform.foreground.value = true
        runCurrent()
        assertIs<MaxLoadState.Showing>(ad.state.value)
        assertTrue(reports.isEmpty())

        platform.foreground.value = false
        runCurrent()
        driver.dismiss()
        runCurrent()
        assertIs<MaxShowResult.Dismissed>(assertIs<MaxAppOpenReturn.Attempted>(reports.single().outcome).showResult)
        assertEquals(placement.id, reports.single().placementId)
        assertTrue(checkNotNull(reports.single().awayFor) >= 0.seconds)
        platform.foreground.value = true
        runCurrent()
        assertIs<MaxAppOpenReturn.CoolingDown>(reports.last().outcome)
        coordinator.stop()
        ad.close()
    }

    @Test
    fun appOpenColdStartWindowExpiresWithoutCancellingThePreload() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(loadingWindow = 1.seconds))
        coordinator.start(backgroundScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) { true }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        platform.foreground.value = true
        runCurrent()
        val driver = platform.drivers.single()
        advanceTimeBy(1.seconds)
        runCurrent()
        driver.loaded()
        runCurrent()
        assertTrue(ad.availability().isReady)
        assertEquals(null, driver.showOptions)
        coordinator.stop()
        ad.close()
    }

    @Test
    fun injectedFullScreenControlDeliversOneScopedLateRewardAndTaggedTelemetry() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val control: MaxFullScreenControl = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        val tags = mutableListOf<String?>()
        val events = mutableListOf<MaxAdEvent>()
        val rewards = mutableListOf<MaxReward>()
        backgroundScope.launch {
            engine.loadTelemetry.collect { if (it is MaxLoadTelemetry.Started) tags += it.request.tag }
        }
        backgroundScope.launch { control.events.collect { events += it } }
        val load = async { withContext(MaxLoadTag("checkout")) { control.load(MaxFullScreenRequest()) } }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        assertIs<MaxLoadState.Ready>(load.await())
        assertTrue(control.availability().isReady)
        val show = async { control.show(MaxFullScreenShowOptions(), rewards::add) }
        runCurrent()
        driver.dismiss()
        assertIs<MaxShowResult.Dismissed>(show.await())
        driver.reward()
        driver.reward()
        runCurrent()
        assertEquals(listOf<String?>("checkout"), tags)
        assertEquals(listOf(MaxReward(2, "coin")), rewards)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.RewardEarned>().size)
        control.close()
    }

    @Test
    fun missingSelectiveStartupIdFailsBeforeConsentAndCanBeCorrected() = runTest {
        for ((resolve, ids) in listOf(
            MaxAdUnitIds::requireAndroid to MaxAdUnitIds(android = "android-unit"),
            MaxAdUnitIds::requireIos to MaxAdUnitIds(ios = "ios-unit"),
        )) {
            val platform = FakePlatform(resolve).apply { consentAllowed = true }
            val engine = engine(platform)
            val configuration = config.copy(consent = MaxConsentConfiguration())
            val failure = assertIs<MaxInitializationState.Failed>(engine.initialize(configuration,
                MaxStartupOptions(adUnits = listOf(ids, MaxAdUnitIds()))))
            assertEquals(MaxAdErrorKind.Configuration, failure.error.kind)
            assertTrue(failure.error.message.contains("MaxAdUnitIds("))
            assertEquals(0, platform.starts)
            assertEquals(0, platform.updates)
            assertFalse(platform.privacyApplied)
            val retry = async { engine.initialize(configuration, MaxStartupOptions(adUnits = listOf(ids))) }
            runCurrent()
            assertEquals(1, platform.starts)
            platform.ready()
            assertIs<MaxInitializationState.Ready>(retry.await())
        }
    }

    @Test
    fun allFullScreenFormatsRejectMissingIdsAndLoadWithOnePlatformConfigured() = runTest {
        for ((resolve, ids) in listOf(
            MaxAdUnitIds::requireAndroid to MaxAdUnitIds(android = "android-unit"),
            MaxAdUnitIds::requireIos to MaxAdUnitIds(ios = "ios-unit"),
        )) {
            val platform = FakePlatform(resolve)
            val engine = readyEngine(platform)
            for (format in listOf(MaxFormat.Interstitial, MaxFormat.Rewarded, MaxFormat.RewardedInterstitial, MaxFormat.AppOpen)) {
                val before = platform.drivers.size
                assertFailsWith<IllegalArgumentException> {
                    engine.fullScreen(format, placement.copy(adUnitIds = MaxAdUnitIds()), MaxPreloadPolicy()) {}
                }
                assertEquals(before, platform.drivers.size)
                val controller = engine.fullScreen(format, placement.copy(adUnitIds = ids), MaxPreloadPolicy()) {}
                val load = async { controller.load() }
                runCurrent()
                platform.drivers.last().loaded()
                assertIs<MaxLoadState.Ready>(load.await())
                assertEquals(resolve(ids), platform.driverUnits.last())
                controller.close()
            }
        }
    }

    @Test
    fun defaultPreloadAllowsOneRetryAndUsesThirtySecondTotalDeadline() = runTest {
        assertEquals(2, MaxPreloadPolicy().attempts)
        assertEquals(30.seconds, MaxPreloadPolicy().loadTimeout)
        val platform = FakePlatform()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val loading = async { ad.load() }
        runCurrent()
        platform.drivers.single().fail()
        runCurrent()
        advanceTimeBy(1999)
        runCurrent()
        assertEquals(1, platform.drivers.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, platform.drivers.size)
        platform.drivers.last().fail()
        assertIs<MaxLoadState.Failed>(loading.await())
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(2, platform.drivers.size)
        ad.close()
    }

    @Test
    fun nonTransientFailuresDoNotUseTheRemainingAttemptBudget() = runTest {
        val failures = listOf(204L, -5001L, -5603L, -5601L, -5205L, 999L).map {
            MaxAdError(MaxAdErrorKind.Load, "Terminal failure", it)
        } + listOf(MaxAdError(MaxAdErrorKind.Consent, "Consent required"), MaxAdError(MaxAdErrorKind.Configuration, "Invalid configuration"))
        for (failure in failures) {
            val platform = FakePlatform()
            val ad = readyEngine(platform).fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(attempts = 4)) {}
            val loading = async { ad.load() }
            runCurrent()
            platform.drivers.single().fail(failure)
            assertEquals(failure, assertIs<MaxLoadState.Failed>(loading.await()).error)
            advanceTimeBy(30.seconds)
            runCurrent()
            assertEquals(1, platform.drivers.size)
            ad.close()
        }
    }

    @Test
    fun defaultExponentialBackoffCapsAtThirtySeconds() = runTest {
        val platform = FakePlatform()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Interstitial, placement,
            MaxPreloadPolicy(attempts = 6, loadTimeout = 120.seconds)) {}
        val loading = async { ad.load() }
        runCurrent()
        for ((index, seconds) in listOf(2, 4, 8, 16, 30).withIndex()) {
            platform.drivers.last().fail()
            runCurrent()
            advanceTimeBy(seconds * 1000L - 1)
            runCurrent()
            assertEquals(index + 1, platform.drivers.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(index + 2, platform.drivers.size)
        }
        platform.drivers.last().fail()
        assertIs<MaxLoadState.Failed>(loading.await())
        ad.close()
    }

    @Test
    fun deadlineIncludesBackoffAndRejectsLateCallbacksFromTimedOutRetry() = runTest {
        for (budget in listOf(1.seconds, 5.seconds)) {
            val platform = FakePlatform()
            val engine = readyEngine(platform)
            val traces = mutableListOf<MaxLoadTelemetry>()
            backgroundScope.launch { engine.loadTelemetry.collect { traces += it } }
            val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(attempts = 4, loadTimeout = budget)) {}
            val loading = async { ad.load() }
            runCurrent()
            platform.drivers.single().fail()
            runCurrent()
            advanceTimeBy(budget)
            runCurrent()
            assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxLoadState.Failed>(loading.await()).error.kind)
            assertEquals(if (budget == 1.seconds) 1 else 2, platform.drivers.size)
            assertTrue(platform.drivers.all { it.closed })
            platform.drivers.forEach { it.loaded() }
            advanceTimeBy(60.seconds)
            runCurrent()
            assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxLoadState.Failed>(ad.state.value).error.kind)
            val started = traces.filterIsInstance<MaxLoadTelemetry.Started>()
            val finished = traces.filterIsInstance<MaxLoadTelemetry.Finished>()
            assertEquals(started.size, finished.size)
            ad.close()
        }
    }

    @Test
    fun displayFailureDoesNotAutomaticallyReload() = runTest {
        for (nativeCallback in listOf(false, true)) {
            val platform = FakePlatform()
            val ad = readyEngine(platform).fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(reloadAfterDisplay = true)) {}
            val loading = async { ad.load() }
            runCurrent()
            val driver = platform.drivers.single()
            driver.loaded()
            loading.await()
            driver.canShow = nativeCallback
            val showing = async { ad.show() }
            runCurrent()
            if (nativeCallback) driver.displayFailed()
            assertIs<MaxShowResult.Unavailable>(showing.await())
            advanceTimeBy(30.seconds)
            runCurrent()
            assertEquals(1, platform.drivers.size)
            assertIs<MaxLoadState.Idle>(ad.state.value)
            ad.close()
        }
    }

    @Test
    fun refillDeadlineDoesNotTruncateThePreviousRewardAndRevenueGrace() = runTest {
        val platform = FakePlatform()
        val events = mutableListOf<MaxAdEvent>()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Rewarded, placement,
            MaxPreloadPolicy(loadTimeout = 100.milliseconds, reloadAfterDisplay = true), onEvent = events::add)
        val loading = async { ad.load() }
        runCurrent()
        val previous = platform.drivers.single()
        previous.loaded()
        loading.await()
        val showing = async { ad.show() }
        runCurrent()
        previous.dismiss()
        assertIs<MaxShowResult.Dismissed>(showing.await())
        advanceTimeBy(500.milliseconds)
        runCurrent()
        assertFalse(previous.closed)
        assertEquals(2, platform.drivers.size)
        previous.reward()
        previous.pay()
        runCurrent()
        assertEquals(1, events.filterIsInstance<MaxAdEvent.RewardEarned>().size)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Paid>().size)
        assertEquals(2, platform.drivers.size)
        assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxLoadState.Failed>(ad.state.value).error.kind)
        val retry = async { ad.load() }
        runCurrent()
        platform.drivers.last().loaded()
        assertIs<MaxLoadState.Ready>(retry.await())
        assertEquals(null, platform.drivers.last().showOptions)
        ad.close()
    }

    @Test
    fun clearAtDismissalAndInvalidationDuringPresentationPreventAutomaticReload() = runTest {
        for (invalidateDuringShow in listOf(false, true)) {
            val platform = FakePlatform()
            val engine = readyEngine(platform)
            lateinit var ad: MaxFullScreenAd
            ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(reloadAfterDisplay = true)) { event ->
                if (event is MaxAdEvent.Dismissed && !invalidateDuringShow) {
                    engine.scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { ad.cancelPreload() }
                }
            }
            val loading = async { ad.load() }
            runCurrent()
            val driver = platform.drivers.single()
            driver.loaded()
            loading.await()
            val showing = async { ad.show() }
            runCurrent()
            if (invalidateDuringShow) ad.invalidateInventory()
            driver.dismiss()
            assertIs<MaxShowResult.Dismissed>(showing.await())
            advanceTimeBy(30.seconds)
            runCurrent()
            assertEquals(1, platform.drivers.size)
            assertIs<MaxLoadState.Idle>(ad.state.value)
            ad.close()
        }
    }

    @Test fun transientFailureDoesNotEmitTerminalEventBeforeRetrySucceeds() = runTest {
        val platform = FakePlatform()
        val events = mutableListOf<MaxAdEvent>()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(), onEvent = events::add)
        try {
            val loading = async { ad.load() }
            runCurrent()
            platform.drivers.single().fail()
            runCurrent()
            advanceTimeBy(2.seconds)
            runCurrent()
            platform.drivers.last().loaded()
            assertIs<MaxLoadState.Ready>(loading.await())
            assertEquals(0, events.filterIsInstance<MaxAdEvent.LoadFailed>().size)
        } finally { ad.close() }
    }

    @Test fun cancelPreloadInvalidatesAnAlreadyQueuedRequestWithDifferentParameters() = runTest {
        val platform = FakePlatform()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        try {
            val first = async { ad.load(MaxFullScreenRequest(networkExtras = mapOf("request" to "first"))) }
            runCurrent()
            val queued = async { ad.load(MaxFullScreenRequest(networkExtras = mapOf("request" to "queued"))) }
            runCurrent()
            ad.cancelPreload()
            runCurrent()
            assertIs<MaxLoadState.Idle>(first.await())
            assertEquals(1, platform.drivers.size, "A request queued before cancel must not reopen native loading")
            assertTrue(queued.isCompleted)
            assertIs<MaxLoadState.Idle>(ad.state.value)
        } finally { ad.close() }
    }

    @Test fun terminalRetryFailureEmitsOnceAfterStateIsSettled() = runTest {
        val platform = FakePlatform()
        val events = mutableListOf<MaxAdEvent>()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy(), onEvent = events::add)
        val load = async { ad.load() }
        runCurrent()
        platform.drivers.last().fail()
        runCurrent()
        assertTrue(events.isEmpty())
        advanceTimeBy(2.seconds)
        runCurrent()
        platform.drivers.last().fail()
        assertIs<MaxLoadState.Failed>(load.await())
        assertEquals(1, events.filterIsInstance<MaxAdEvent.LoadFailed>().size)
        ad.close()
    }

    @Test fun explicitPolicyKeepsPerFormatTtlAndCustomLifetime() = runTest {
        for ((format, ttl, overrideTtl) in listOf(
            Triple(MaxFormat.Interstitial, 3600.seconds, null), Triple(MaxFormat.Rewarded, 3600.seconds, null),
            Triple(MaxFormat.RewardedInterstitial, 3600.seconds, null), Triple(MaxFormat.AppOpen, 14400.seconds, null),
            Triple(MaxFormat.Rewarded, 3.seconds, 3.seconds), Triple(MaxFormat.AppOpen, 3.seconds, 3.seconds))) {
            val platform = FakePlatform()
            val ad = readyEngine(platform).fullScreen(format, placement, MaxPreloadPolicy(reloadAfterDisplay = true, lifetime = overrideTtl)) {}
            val load = async { ad.load() }
            runCurrent()
            platform.drivers.single().loaded()
            load.await()
            advanceTimeBy(ttl - 1.milliseconds)
            runCurrent()
            assertIs<MaxLoadState.Ready>(ad.state.value)
            advanceTimeBy(1.milliseconds)
            runCurrent()
            assertIs<MaxLoadState.Idle>(ad.state.value)
            assertTrue(platform.drivers.single().closed)
            ad.close()
        }
    }

    @Test fun lateRewardsBelongToTheirPresentationWhileTheNextAdIsShowing() = runTest {
        val platform = FakePlatform()
        val grants = mutableListOf<String>()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(reloadAfterDisplay = true)) {}
        val loading = async { ad.load() }
        runCurrent()
        val first = platform.drivers.single()
        first.loaded()
        loading.await()
        val showA = async { ad.show(MaxFullScreenShowOptions()) { grants += "A" } }
        runCurrent()
        first.dismiss()
        assertEquals(null, assertIs<MaxShowResult.Dismissed>(showA.await()).reward)
        runCurrent()
        val second = platform.drivers.last()
        assertEquals(2, platform.drivers.size)
        second.loaded()
        runCurrent()
        val showB = async { ad.show(MaxFullScreenShowOptions()) { grants += "B" } }
        runCurrent()
        advanceTimeBy(5.seconds)
        first.reward()
        first.reward()
        first.pay()
        runCurrent()
        assertEquals(listOf("A"), grants)
        assertTrue(first.closed)
        second.reward()
        second.pay()
        second.dismiss()
        assertEquals(MaxReward(2, "coin"), assertIs<MaxShowResult.Dismissed>(showB.await()).reward)
        assertEquals(listOf("A", "B"), grants)
        ad.close()
    }

    @Test fun closedControllerBoundsCallbackRetentionAndCannotUnregisterItsSuccessor() = runTest {
        val platform = FakePlatform()
        val events = mutableListOf<MaxAdEvent>()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(), onEvent = events::add)
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        val show = async { ad.show() }
        runCurrent()
        driver.dismiss()
        show.await()
        ad.close()
        val replacement = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        advanceTimeBy(29999)
        runCurrent()
        assertFalse(driver.closed)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(driver.closed)
        driver.reward()
        driver.pay()
        runCurrent()
        assertTrue(events.none { it is MaxAdEvent.RewardEarned || it is MaxAdEvent.Paid })
        assertFailsWith<IllegalStateException> { engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {} }
        replacement.close()
        engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}.close()
    }

    @Test fun openControllerRetiresLateCallbacksOnlyOnLoadAfterGrace() = runTest {
        for (actionAfterGrace in listOf("none", "load", "close")) {
            val platform = FakePlatform()
            val grants = mutableListOf<MaxReward>()
            val ad = readyEngine(platform).fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
            val initial = async { ad.load() }
            runCurrent()
            val old = platform.drivers.single()
            old.loaded()
            initial.await()
            val show = async { ad.show(MaxFullScreenShowOptions(), grants::add) }
            runCurrent()
            old.dismiss()
            show.await()
            advanceTimeBy(31.seconds)
            runCurrent()
            assertFalse(old.closed)
            if (actionAfterGrace == "load") {
                val next = async { ad.load() }
                runCurrent()
                assertTrue(old.closed)
                platform.drivers.last().loaded()
                next.await()
            }
            if (actionAfterGrace == "close") {
                ad.close()
                assertTrue(old.closed)
            }
            old.reward()
            old.reward()
            old.pay()
            runCurrent()
            assertEquals(if (actionAfterGrace == "none") 1 else 0, grants.size)
            assertTrue(old.closed)
            ad.close()
        }
    }

    @Test fun loadBeforeGraceKeepsOldCallbacksAndCacheHitAfterGraceRetiresThem() = runTest {
        val platform = FakePlatform()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        val initial = async { ad.load() }
        runCurrent()
        val old = platform.drivers.single()
        old.loaded()
        initial.await()
        val show = async { ad.show() }
        runCurrent()
        old.dismiss()
        show.await()
        advanceTimeBy(29.seconds)
        val next = async { ad.load() }
        runCurrent()
        assertFalse(old.closed)
        platform.drivers.last().loaded()
        next.await()
        advanceTimeBy(1.seconds)
        assertIs<MaxLoadState.Ready>(ad.load())
        assertTrue(old.closed)
        assertEquals(2, platform.drivers.size)
        ad.close()
    }

    @Test fun cancelWhileShowingBlocksRefillButPreservesThatPresentationsLateReward() = runTest {
        val platform = FakePlatform()
        val grants = mutableListOf<MaxReward>()
        val ad = readyEngine(platform).fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(reloadAfterDisplay = true)) {}
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        val show = async { ad.show(MaxFullScreenShowOptions(), grants::add) }
        runCurrent()
        ad.cancelPreload()
        assertFalse(driver.closed)
        driver.dismiss()
        show.await()
        advanceTimeBy(5.seconds)
        driver.reward()
        driver.pay()
        runCurrent()
        assertEquals(listOf(MaxReward(2, "coin")), grants)
        assertEquals(1, platform.drivers.size)
        assertTrue(driver.closed)
        assertIs<MaxLoadState.Idle>(ad.state.value)
        ad.close()
    }

    @Test fun consentRevokedDuringBeforeSdkHookPreventsNativeStartup() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true; holdConsent = true }
        val engine = engine(platform)
        val gate = CompletableDeferred<Unit>()
        val options = MaxStartupOptions(startFromStoredConsent = true,
            suspendingInitializationHooks = listOf(MaxSuspendingInitializationHook { phase, _ ->
                if (phase == MaxInitializationPhase.BeforeSdk) gate.await()
            }))
        val startup = async { engine.initialize(config.copy(consent = MaxConsentConfiguration()), options) }
        runCurrent()
        assertEquals(0, platform.starts)
        platform.consentAllowed = false
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
        gate.complete(Unit)
        assertEquals(MaxAdErrorKind.Consent, assertIs<MaxInitializationState.Failed>(startup.await()).error.kind)
        assertEquals(0, platform.starts)
        assertFalse(platform.privacyApplied)
        // No native handoff occurred, so a corrected startup remains possible.
        val retry = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(retry.await())
    }

    @Test fun storedConsentCannotStartSdkBeforeTheNativeInfoRequestHasAHost() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true; holdConsent = true; host = false }
        val engine = engine(platform)
        val options = MaxStartupOptions(startFromStoredConsent = true)
        val startup = async { engine.initialize(config.copy(consent = MaxConsentConfiguration()), options) }
        runCurrent()
        assertEquals(0, platform.updates)
        assertEquals(0, platform.starts)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.NoHost, assertIs<MaxInitializationState.Failed>(startup.await()).error.kind)
        assertEquals(0, platform.starts)
        val retry = async { engine.initialize(config.copy(consent = MaxConsentConfiguration()), options) }
        runCurrent()
        platform.host = true
        advanceTimeBy(50.milliseconds)
        runCurrent()
        assertEquals(1, platform.updates)
        assertEquals(1, platform.starts)
        platform.ready()
        assertIs<MaxInitializationState.Ready>(retry.await())
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
    }

    @Test fun startupTimeoutKeepsNativeIdentityAndAdoptsLateReadinessOnRetry() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        var afterHooks = 0
        val options = MaxStartupOptions(initializationHooks = listOf(MaxInitializationHook {
            if (it == MaxInitializationPhase.AfterSdk) afterHooks++
        }))
        val first = async { engine.initialize(config, options) }
        runCurrent()
        advanceTimeBy(40.seconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxInitializationState.Failed>(first.await()).error.kind)
        assertEquals(MaxAdErrorKind.Configuration, assertIs<MaxInitializationState.Failed>(
            engine.initialize(config.copy(sdkKey = "different")),
        ).error.kind)
        platform.ready()
        runCurrent()
        assertFalse(engine.canLoad)
        assertIs<MaxInitializationState.Ready>(engine.initialize(config, options))
        platform.ready()
        runCurrent()
        assertEquals(1, platform.starts)
        assertEquals(1, afterHooks)
        assertTrue(engine.canLoad)
    }

    @Test fun managedConsentStartupDoesNotTimeOutInteractiveUi() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val startup = async { engine.initialize(config, MaxStartupOptions(
            managedConsent = MaxManagedConsent("https://example.com/privacy"),
        )) }
        runCurrent()
        advanceTimeBy(360.seconds)
        runCurrent()
        assertFalse(startup.isCompleted)
        platform.ready()
        assertIs<MaxInitializationState.Ready>(startup.await())
    }

    @Test fun timedOutConsentInfoCannotPresentButStillReconcilesRevocation() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true; holdConsent = true }
        val engine = engine(platform)
        val startup = async { engine.initialize(config.copy(consent = MaxConsentConfiguration()), MaxStartupOptions(startFromStoredConsent = true)) }
        runCurrent()
        platform.ready()
        startup.await()
        val late = checkNotNull(platform.deferredConsent)
        advanceTimeBy(20.seconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.Timeout, engine.consent.value.error?.kind)
        assertTrue(engine.canLoad)
        platform.consentAllowed = false
        late(null)
        runCurrent()
        assertEquals(0, platform.formShows)
        assertFalse(engine.canLoad)
        assertEquals(MaxAdErrorKind.Timeout, engine.consent.value.error?.kind)
    }

    @Test fun activeFormHasNoDeadlineAndDuplicatePrivacyRequestsDecline() = runTest {
        val platform = FakePlatform().apply { holdForm = true }
        val engine = engine(platform)
        val first = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        advanceTimeBy(360.seconds)
        runCurrent()
        assertFalse(first.isCompleted)
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertEquals(1, platform.formShows)
        platform.consentAllowed = true
        checkNotNull(platform.formCallback)(null)
        assertTrue(first.await().canRequestAds)
        assertEquals(null, engine.consent.value.error)
    }

    @Test fun privacyClaimPreventsASecondQueuedFormAndReset() = runTest {
        val platform = FakePlatform().apply { holdConsent = true; holdForm = true }
        val engine = engine(platform)
        val info = async { engine.refreshConsent(MaxConsentConfiguration(), false) }
        runCurrent()
        val privacy = async { engine.showPrivacyOptions() }
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertFailsWith<IllegalStateException> { engine.resetConsent() }
        assertEquals(0, platform.formShows)
        checkNotNull(platform.deferredConsent)(null)
        info.await()
        runCurrent()
        assertEquals(1, platform.formShows)
        checkNotNull(platform.formCallback)(null)
        privacy.await()
        engine.resetConsent()
        assertEquals(1, platform.resets)
    }

    @Test fun cancelledQueuedPrivacyClaimIsReleasedWithoutOpeningUi() = runTest {
        val platform = FakePlatform().apply { holdConsent = true }
        val engine = engine(platform)
        val info = async { engine.refreshConsent(MaxConsentConfiguration(), false) }
        runCurrent()
        val privacy = async { engine.showPrivacyOptions() }
        runCurrent()
        privacy.cancel()
        runCurrent()
        checkNotNull(platform.deferredConsent)(null)
        info.await()
        runCurrent()
        assertEquals(0, platform.formShows)
        engine.showPrivacyOptions()
        assertEquals(1, platform.formShows)
    }

    @Test fun cancelledInfoWaiterCannotOpenFormOnLateCallback() = runTest {
        val platform = FakePlatform().apply { holdConsent = true }
        val engine = engine(platform)
        val first = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        first.cancel()
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        platform.consentAllowed = true
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
        assertEquals(0, platform.formShows)
        assertTrue(engine.consent.value.canRequestAds)
        engine.showPrivacyOptions()
        assertEquals(1, platform.formShows)
    }

    @Test fun cancelledFormKeepsNativeSlotUntilCallbackAndReconcilesState() = runTest {
        val platform = FakePlatform().apply { holdForm = true }
        val engine = engine(platform)
        val first = async { engine.showPrivacyOptions() }
        runCurrent()
        first.cancel()
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        platform.consentAllowed = true
        checkNotNull(platform.formCallback)(null)
        runCurrent()
        assertTrue(engine.consent.value.canRequestAds)
        platform.holdForm = false
        engine.showPrivacyOptions()
        assertEquals(2, platform.formShows)
    }

    @Test fun abandonedFormBackstopCannotReleaseANewerFormFromItsLateCallback() = runTest {
        val platform = FakePlatform().apply { holdForm = true }
        val engine = engine(platform)
        val first = async { engine.showPrivacyOptions() }
        runCurrent()
        val oldCallback = checkNotNull(platform.formCallback)
        advanceTimeBy(100.seconds)
        first.cancel()
        runCurrent()
        advanceTimeBy(200.seconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.Timeout, engine.consent.value.error?.kind)
        val second = async { engine.showPrivacyOptions() }
        runCurrent()
        oldCallback(null)
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertFalse(second.isCompleted)
        checkNotNull(platform.formCallback)(null)
        second.await()
    }

    @Test fun consentWaitsBrieflyForAHostAndCanRetryAfterNoHost() = runTest {
        val platform = FakePlatform().apply { host = false }
        val engine = engine(platform)
        val missing = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(MaxAdErrorKind.NoHost, missing.await().error?.kind)
        assertEquals(0, platform.updates)
        val retry = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        advanceTimeBy(500.milliseconds)
        platform.host = true
        advanceTimeBy(50.milliseconds)
        runCurrent()
        assertEquals(null, retry.await().error)
        assertEquals(1, platform.updates)
    }

    @Test fun consentReacquiresHostAfterInfoUpdateBeforeHandingOffForm() = runTest {
        val platform = FakePlatform().apply { holdConsent = true }
        val engine = engine(platform)
        val first = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        platform.host = false
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
        assertEquals(0, platform.formShows)
        advanceTimeBy(1.seconds)
        platform.host = true
        advanceTimeBy(50.milliseconds)
        runCurrent()
        first.await()
        assertEquals(1, platform.formShows)
    }

    @Test fun cancellationDuringConsentFormHostWaitDoesNotPresentLater() = runTest {
        val platform = FakePlatform().apply { holdConsent = true }
        val engine = engine(platform)
        val first = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        platform.host = false
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
        first.cancel()
        runCurrent()
        platform.host = true
        advanceTimeBy(50.milliseconds)
        runCurrent()
        assertEquals(0, platform.formShows)
        engine.showPrivacyOptions()
        assertEquals(1, platform.formShows)
    }

    @Test fun trackingWaitsForForegroundAndCoalescesConcurrentCallers() = runTest {
        val platform = FakePlatform().apply { host = false; tracking = MaxTrackingAuthorization.NotDetermined; holdTracking = true }
        val engine = engine(platform)
        val first = async { engine.requestTrackingAuthorization() }
        val second = async { engine.requestTrackingAuthorization() }
        runCurrent()
        assertEquals(0, platform.trackingPrompts)
        advanceTimeBy(1.seconds)
        platform.host = true
        advanceTimeBy(50.milliseconds)
        runCurrent()
        assertEquals(1, platform.trackingPrompts)
        first.cancel()
        platform.tracking = MaxTrackingAuthorization.Authorized
        checkNotNull(platform.trackingCallback)(platform.tracking)
        assertEquals(MaxTrackingAuthorization.Authorized, second.await())
        assertEquals(MaxTrackingAuthorization.Authorized, engine.requestTrackingAuthorization())
        assertEquals(1, platform.trackingPrompts)
    }

    @Test fun trackingMissingHostAndMissingCallbackReturnActualStatusWithinBounds() = runTest {
        val platform = FakePlatform().apply { host = false; tracking = MaxTrackingAuthorization.NotDetermined; holdTracking = true }
        val engine = engine(platform)
        val noHost = async { engine.requestTrackingAuthorization() }
        runCurrent()
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(MaxTrackingAuthorization.NotDetermined, noHost.await())
        assertEquals(0, platform.trackingPrompts)
        platform.host = true
        val noCallback = async { engine.requestTrackingAuthorization() }
        runCurrent()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(MaxTrackingAuthorization.NotDetermined, noCallback.await())
        platform.promptAvailable = false
        assertEquals(MaxTrackingAuthorization.NotDetermined, engine.requestTrackingAuthorization())
        assertEquals(1, platform.trackingPrompts)
    }

    private class FakePlatform(private val resolveUnit: (MaxAdUnitIds) -> String = MaxAdUnitIds::requireAndroid) : MaxPlatform {
        override val foreground = MutableStateFlow(false)
        var starts = 0
        var updates = 0
        var deferredConsent: ((MaxAdError?) -> Unit)? = null
        var holdConsent = false
        var holdForm = false
        var formShows = 0
        var resets = 0
        var formCallback: ((MaxAdError?) -> Unit)? = null
        var tracking = MaxTrackingAuthorization.Unavailable
        var promptAvailable = true
        var holdTracking = false
        var trackingPrompts = 0
        var trackingCallback: ((MaxTrackingAuthorization) -> Unit)? = null
        override val trackingPromptAvailable get() = promptAvailable
        var testModeEnabled = true
        var startupOptions: MaxStartupOptions? = null
        var managedPrivacyShows = 0
        override val sdkVersion = "test"
        var host = true
        var consentAllowed = false
        var privacyApplied = false
        var audioMuted = false
        val muted: Boolean get() = audioMuted
        var consentValidationError: MaxAdError? = null
        val driverPlacements = mutableListOf<MaxPlacement>()
        val driverUnits = mutableListOf<String>()
        var networks = emptyList<MaxMediatedNetwork>()
        private var callback: ((MaxInitializationState.Ready) -> Unit)? = null
        val drivers = mutableListOf<FakeDriver>()

        override val hasPresentationHost: Boolean get() = host
        override fun adUnitId(ids: MaxAdUnitIds) = resolveUnit(ids)
        override fun start(config: MaxConfiguration, options: MaxStartupOptions, onReady: (MaxInitializationState.Ready) -> Unit) {
            starts++
            startupOptions = options
            callback = onReady
        }
        fun ready() {
            checkNotNull(callback)(MaxInitializationState.Ready("US", testModeEnabled))
        }
        override fun showMediationDebugger() = Unit
        override fun showCreativeDebugger() = Unit
        override fun managedPrivacyOptionsAvailable() = true
        override fun showManagedPrivacyOptions(completed: (MaxAdError?) -> Unit) {
            managedPrivacyShows++
            completed(null)
        }
        override fun mediatedNetworks(): List<MaxMediatedNetwork> = networks
        override fun setPublisherId(id: String?) = Unit
        override fun setPrivacy(privacy: MaxPrivacy) {
            privacyApplied = true
        }
        override fun setMuted(muted: Boolean) { audioMuted = muted }
        override fun validateConsentConfiguration(config: MaxConsentConfiguration) = consentValidationError
        override fun consentState() = MaxConsentState(canRequestAds = consentAllowed)
        override fun updateConsent(config: MaxConsentConfiguration, completed: (MaxAdError?) -> Unit) {
            updates++
            if (holdConsent) deferredConsent = completed else completed(null)
        }
        override fun presentConsentForm(completed: (MaxAdError?) -> Unit) = showPrivacyOptions(completed)
        override fun showPrivacyOptions(completed: (MaxAdError?) -> Unit) {
            formShows++
            if (holdForm) formCallback = completed else completed(null)
        }
        override fun resetConsent() { resets++ }
        override fun trackingAuthorization() = tracking
        override fun requestTrackingAuthorization(completed: (MaxTrackingAuthorization) -> Unit) {
            trackingPrompts++
            if (holdTracking) trackingCallback = completed else completed(trackingAuthorization())
        }
        override fun fullscreen(
            format: MaxFormat,
            unitId: String,
            placement: MaxPlacement,
            onEvent: (MaxAdEvent) -> Unit,
            onRequest: (String) -> Unit,
            onReloadExpired: (MaxAdInfo) -> Unit,
        ) = FakeDriver(placement.id, onEvent, onReloadExpired).also {
            drivers += it
            driverPlacements += placement
            driverUnits += unitId
        }
    }

    private class FakeDriver(
        private val id: String,
        private val callback: (MaxAdEvent) -> Unit,
        val reloadExpired: (MaxAdInfo) -> Unit,
    ) : MaxFullScreenDriver {
        private var ready = false
        var closed = false
        override val isReady: Boolean get() = ready
        override fun load() = Unit
        var showOptions: MaxFullScreenShowOptions? = null
        var canShow = true
        override fun show() = canShow
        override fun show(options: MaxFullScreenShowOptions): Boolean {
            showOptions = options
            return canShow
        }
        override fun close() { closed = true }
        fun loaded() {
            ready = true
            callback(MaxAdEvent.Loaded(id, info))
        }
        fun fail(error: MaxAdError = MaxAdError(MaxAdErrorKind.Load, "Network error", -1000)) =
            callback(MaxAdEvent.LoadFailed(id, error))
        fun displayFailed() = callback(MaxAdEvent.DisplayFailed(id, MaxAdError(MaxAdErrorKind.Display, "Display failed")))
        fun reward() = callback(MaxAdEvent.RewardEarned(id, MaxReward(2, "coin")))
        fun dismiss() = callback(MaxAdEvent.Dismissed(id, info))
        fun pay() = callback(MaxAdEvent.Paid(id, info, MaxAdValue(1, MaxRevenuePrecision.Exact)))
    }

    private companion object {
        val config = MaxConfiguration("test-key", consent = MaxConsentConfiguration(MaxConsentMode.AppManaged))
        val placement = MaxPlacement("slot", MaxAdUnitIds("android-unit", "ios-unit"))
        val info = MaxAdInfo("unit", "test network", null, null, null, null)
    }
}
