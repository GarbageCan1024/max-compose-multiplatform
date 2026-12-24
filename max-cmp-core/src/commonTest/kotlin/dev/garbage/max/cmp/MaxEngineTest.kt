package dev.garbage.max.cmp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import kotlin.time.TestTimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class MaxEngineTest {
    @Test fun currentPlatformIdsAreTrimmedBeforeOwnershipAndPoolChecks() = runTest {
        val padded = MaxAdUnitIds("  android-unit\n", "\tios-unit ")
        for (resolve in listOf(MaxAdUnitIds::requireAndroid, MaxAdUnitIds::requireIos)) {
            val engine = readyEngine(FakePlatform(resolve))
            val ad = engine.fullScreen(MaxFormat.Rewarded, placement.copy(adUnitIds = padded), MaxPreloadPolicy()) {}
            assertEquals(resolve(placement.adUnitIds), resolve(padded))
            assertFailsWith<IllegalArgumentException> {
                validateFullScreenPoolUnits(listOf(padded, placement.adUnitIds), resolve)
            }
            assertFailsWith<IllegalStateException> {
                engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
            }
            ad.close()
        }
    }

    @Test fun anImmediateIdleObserverCanReplaceACancelledLoad() = runTest {
        for (initiallyReady in listOf(true, false)) {
            val platform = FakePlatform()
            val engine = readyEngine(platform)
            val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
            val initial = async { ad.load() }
            runCurrent()
            val old = platform.drivers.single()
            if (initiallyReady) {
                old.loaded()
                assertIs<MaxLoadState.Ready>(initial.await())
            }
            lateinit var replacement: Deferred<MaxLoadState>
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                ad.state.first { it == MaxLoadState.Idle }
                replacement = engine.scope.async(start = CoroutineStart.UNDISPATCHED) { ad.load() }
            }
            ad.cancelPreload()
            runCurrent()
            if (!initiallyReady) assertEquals(MaxLoadState.Idle, initial.await())
            assertTrue(old.closed)
            assertEquals(2, platform.drivers.size)
            old.loaded()
            runCurrent()
            assertFalse(replacement.isCompleted)
            assertEquals(MaxLoadState.Loading, ad.state.value)
            platform.drivers.last().loaded()
            assertIs<MaxLoadState.Ready>(replacement.await())
            assertTrue(ad.availability().isReady)
            ad.close()
        }
    }

    @Test fun cancellationBeforeMainThreadAdmissionDiscardsTheQueuedRequest() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val caller = this
        val queued = withContext(engine.dispatcher) {
            val request = caller.async(start = CoroutineStart.UNDISPATCHED) { ad.load() }
            ad.cancelPreload()
            request
        }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        assertEquals(MaxLoadState.Idle, queued.await())
        ad.close()
    }

    @Test fun publisherChangesInvalidateBothSingleAndPoolRequestsBeforeDispatch() = runTest {
        checkQueuedInventoryChange { updatePublisherId("next") }
    }

    @Test fun privacyChangesInvalidateBothSingleAndPoolRequestsBeforeDispatch() = runTest {
        checkQueuedInventoryChange { updatePrivacy(MaxPrivacy(hasUserConsent = true)) }
    }

    private suspend fun TestScope.checkQueuedInventoryChange(change: suspend MaxEngine.() -> Unit) {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val pooled = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        val pool = MaxFullScreenPool(listOf(pooled))
        val caller = this
        val request = MaxFullScreenRequest(networkExtras = mapOf("context" to "old"))
        val (single, batch) = withContext(engine.dispatcher) {
            val single = caller.async(start = CoroutineStart.UNDISPATCHED) { ad.load(request) }
            val batch = engine.scope.async(start = CoroutineStart.UNDISPATCHED) { pool.preload(request) }
            engine.change()
            single to batch
        }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        assertEquals(MaxLoadState.Idle, single.await())
        assertEquals(listOf<MaxLoadState>(MaxLoadState.Idle), batch.await())
        val retry = async { pool.preload() }
        runCurrent()
        assertTrue(platform.driverPlacements.single().networkExtras.isEmpty())
        platform.drivers.single().loaded()
        assertIs<MaxLoadState.Ready>(retry.await().single())
        pool.close()
        ad.close()
    }

    @Test fun invalidatingOneDriverCannotReenterAnotherPlacementsOldInventory() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val first = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val second = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        val pool = MaxFullScreenPool(listOf(first, second))
        val initial = async { pool.preload() }
        runCurrent()
        platform.drivers.forEach { it.loaded() }
        initial.await()
        lateinit var check: Deferred<Pair<Boolean, MaxShowResult>>
        lateinit var load: Deferred<MaxLoadState>
        platform.drivers.first().onClose = {
            check = engine.scope.async(start = CoroutineStart.UNDISPATCHED) {
                second.availability().isReady to second.show()
            }
            load = engine.scope.async(start = CoroutineStart.UNDISPATCHED) { first.load() }
        }
        engine.updatePublisherId("next")
        runCurrent()
        assertTrue(check.isCompleted)
        assertFalse(check.await().first)
        assertIs<MaxShowResult.Unavailable>(check.await().second)
        assertIs<MaxLoadState.Idle>(load.await())
        assertTrue(platform.drivers.all { it.closed && it.showOptions == null })
        assertEquals(2, platform.drivers.size)
        assertFalse(engine.presentationBusy)
        pool.close()
    }

    @Test fun cancelledOwnerCanReleaseSingleAndPooledControllersAndReuseTheirUnits() = runTest {
        val engine = readyEngine(FakePlatform())
        val formats = listOf(MaxFormat.Interstitial, MaxFormat.Rewarded, MaxFormat.AppOpen)
        val ads = formats.map { engine.fullScreen(it, placement, MaxPreloadPolicy()) {} }
        val pool = MaxFullScreenPool(ads.drop(1))
        val owner = launch {
            try {
                awaitCancellation()
            } finally {
                ads.first().close()
                pool.close()
            }
        }
        runCurrent()
        owner.cancelAndJoin()
        assertTrue(ads.all { it.state.value == MaxLoadState.Closed })
        formats.forEach { engine.fullScreen(it, placement, MaxPreloadPolicy()) {}.close() }
    }

    @Test fun cancelledAppOpenHandoffDoesNotLeaveAColdStartObserverInTheExternalScope() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad)
        val start = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.start(backgroundScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) { true }
        }
        engine.scope.launch { start.cancel() }
        runCurrent()
        assertTrue(start.isCancelled)
        platform.foreground.value = true
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        val next = coordinator.start(backgroundScope) { true }
        runCurrent()
        assertTrue(next.isActive)
        platform.drivers.single().loaded()
        runCurrent()
        assertIs<MaxLoadState.Ready>(ad.state.value)
        coordinator.stop()
        ad.close()
    }

    @Test fun cancelledOwnerCanStopAnAppOpenJobInAnotherScope() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad)
        val job = coordinator.start(backgroundScope) { true }
        val owner = launch {
            try {
                awaitCancellation()
            } finally {
                coordinator.stop()
            }
        }
        runCurrent()
        assertTrue(job.isActive)
        owner.cancelAndJoin()
        platform.foreground.value = true
        runCurrent()
        assertTrue(job.isCancelled)
        assertTrue(platform.drivers.isEmpty())
        ad.close()
    }

    @Test fun cancellingPoolBeforeItsChildrenStartInvalidatesOnlyThatBatch() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val units = listOf(placement, placement.copy(adUnitIds = MaxAdUnitIds("other", "other-ios")))
        val pool = MaxFullScreenPool(units.map { engine.fullScreen(MaxFormat.Rewarded, it, MaxPreloadPolicy()) {} })
        val queued = withContext(engine.dispatcher) {
            val batch = engine.scope.async(start = CoroutineStart.UNDISPATCHED) { pool.preload() }
            pool.cancelPreload()
            batch
        }
        runCurrent()
        assertTrue(platform.drivers.isEmpty())
        assertTrue(queued.await().all { it == MaxLoadState.Idle })
        val next = async { pool.preload() }
        runCurrent()
        assertEquals(2, platform.drivers.size)
        platform.drivers.forEach { it.loaded() }
        assertTrue(next.await().all { it is MaxLoadState.Ready })
        pool.close()
    }

    @Test fun replacementRevokesReadinessBeforeADispatchedShow() = runTest {
        checkReplacementShow(StandardTestDispatcher(testScheduler))
    }

    @Test fun replacementRevokesReadinessBeforeAReentrantShow() = runTest {
        checkReplacementShow(UnconfinedTestDispatcher(testScheduler))
    }

    private suspend fun TestScope.checkReplacementShow(dispatcher: CoroutineDispatcher) {
        val platform = FakePlatform()
        val engine = MaxEngine({ platform }, dispatcher, testScheduler.timeSource)
        val start = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        start.await()
        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        try {
            val initial = async { ad.load() }
            runCurrent()
            val old = platform.drivers.single()
            old.loaded()
            assertIs<MaxLoadState.Ready>(initial.await())
            val rewards = mutableListOf<MaxReward>()
            val (replacement, show) = engine.scope.async {
                val request = MaxFullScreenRequest(networkExtras = mapOf("request" to "replacement"))
                val load = engine.scope.async(start = CoroutineStart.UNDISPATCHED) { ad.load(request) }
                val show = engine.scope.async(start = CoroutineStart.UNDISPATCHED) {
                    ad.show(MaxFullScreenShowOptions(), { rewards += it })
                }
                load to show
            }.await()
            runCurrent()
            assertEquals(null, old.showOptions)
            assertTrue(old.closed)
            assertFalse(ad.availability().isReady)
            assertTrue(show.isCompleted)
            assertEquals(MaxAdErrorKind.NotReady, assertIs<MaxShowResult.Unavailable>(show.await()).error.kind)
            assertFalse(engine.presentationBusy)
            old.reward()
            old.dismiss()
            val current = platform.drivers.last()
            current.loaded()
            assertIs<MaxLoadState.Ready>(replacement.await())
            val next = async { ad.show(MaxFullScreenShowOptions(), { rewards += it }) }
            runCurrent()
            current.reward()
            current.dismiss()
            assertIs<MaxShowResult.Dismissed>(next.await())
            assertEquals(1, rewards.size)
            assertFalse(engine.presentationBusy)
            ad.close()
        } finally {
            // Never let an unexpectedly stuck presentation keep the test scheduler running.
            engine.scope.cancel()
        }
    }

    @Test fun elapsedGraceRejectsCallbacksEvenIfMainThreadCleanupIsDelayed() = runTest {
        val platform = FakePlatform()
        val clock = TestTimeSource()
        val engine = MaxEngine({ platform }, StandardTestDispatcher(testScheduler), clock)
        val start = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        start.await()
        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) {}
        val req = async { ad.load() }
        runCurrent()
        val original = platform.drivers.single()
        original.loaded()
        req.await()
        var payments = 0
        val subscription = engine.addRevenueListener { payments++ }
        var rewards = 0
        val shown = async { ad.show(MaxFullScreenShowOptions()) { rewards++ } }
        runCurrent()
        original.dismiss()
        shown.await()
        // Elapsed time advances independently from the dispatcher's delay queue.
        clock += 35.seconds
        original.reward()
        original.pay()
        runCurrent()
        assertEquals(0, rewards)
        assertEquals(0, payments)
        assertTrue(original.closed)
        subscription.close()
        ad.close()
    }

    @Test fun cancelledRevenueSubscriptionHandoffCannotLeaveAnOrphanListener() = runTest {
        val engine = readyEngine(FakePlatform())
        var payments = 0
        val registration = async(start = CoroutineStart.UNDISPATCHED) {
            engine.addRevenueListener { payments++ }
        }
        engine.scope.launch { registration.cancel() }
        runCurrent()
        assertTrue(registration.isCancelled)
        val live = engine.addRevenueListener { payments++ }
        engine.emit(MaxAdEvent.Paid("slot", info, MaxAdValue(1, MaxRevenuePrecision.Exact)))
        assertEquals(1, payments)
        live.close()
    }

    @Test fun revenueListenerClosesInACancelledOwnersFinallyBlock() = runTest {
        val engine = readyEngine(FakePlatform())
        var payments = 0
        val event = MaxAdEvent.Paid("slot", info, MaxAdValue(1, MaxRevenuePrecision.Exact))
        val collector = launch {
            val sub = engine.addRevenueListener { payments++ }
            try {
                awaitCancellation()
            } finally {
                sub.close()
            }
        }
        runCurrent()
        engine.emit(event)
        assertEquals(1, payments)
        collector.cancelAndJoin()
        engine.emit(event)
        assertEquals(1, payments)
    }

    @Test fun cancelledAppOpenWaitersStillStartCooldownAtNativeDismissal() = runTest {
        for (coldStart in listOf(false, true)) {
            val platform = FakePlatform()
            val engine = readyEngine(platform)
            val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy(reloadAfterDisplay = true)) {}
            val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
            val load = async { ad.load() }
            runCurrent()
            val original = platform.drivers.single()
            original.loaded()
            load.await()
            if (!coldStart) coordinator.onBackground()
            val waiter = async {
                if (coldStart) coordinator.showAtColdStart { true } else coordinator.showOnReturn { true }
            }
            runCurrent()
            waiter.cancelAndJoin()
            assertTrue(engine.presentationBusy)
            assertFalse(original.closed)
            coordinator.onBackground()
            assertIs<MaxAppOpenReturn.AnotherAdShowing>(coordinator.evaluateReturn { true })
            original.dismiss()
            runCurrent()
            assertFalse(engine.presentationBusy)
            assertEquals(2, platform.drivers.size)
            val fresh = platform.drivers.last()
            fresh.loaded()
            runCurrent()
            coordinator.onBackground()
            val next = async { coordinator.evaluateReturn { true } }
            runCurrent()
            if (engine.presentationBusy) fresh.dismiss()
            assertIs<MaxAppOpenReturn.CoolingDown>(next.await())
            assertEquals(null, fresh.showOptions)
            ad.close()
        }
    }

    @Test fun cancelledAppOpenWaiterDoesNotStartCooldownOnDisplayFailure() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        val waiter = async { coordinator.showAtColdStart { true } }
        runCurrent()
        waiter.cancelAndJoin()
        driver.displayFailed()
        runCurrent()
        coordinator.onBackground()
        assertIs<MaxAppOpenReturn.NoAdLoaded>(coordinator.evaluateReturn { true })
        ad.close()
    }

    @Test fun cancelledWarmPresentationPreloadIsNotRestartedOnReturn() = runTest {
        checkWarmReload(cancel = true)
    }

    @Test fun failedWarmPresentationDoesNotTriggerAnAutomaticLoad() = runTest {
        checkWarmReload(fail = true)
    }

    @Test fun successfulWarmPresentationStillRefillsOnReturn() = runTest {
        checkWarmReload()
    }

    @Test fun warmReturnPreservesExplicitParametersWithOnlyOneRefillOwner() = runTest {
        for (controllerRefills in listOf(false, true)) {
            val platform = FakePlatform()
            val engine = readyEngine(platform)
            val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy(reloadAfterDisplay = controllerRefills)) {}
            val request = MaxFullScreenRequest(
                networkExtras = mapOf("placement" to "warm"),
                localExtras = mapOf("section" to MaxLocalExtra.Text("store")),
            )
            val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
            platform.foreground.value = true
            coordinator.start(backgroundScope, MaxAppOpenLifecycleOptions(preloadOnStart = false)) { true }
            val initial = async { ad.load(request) }
            runCurrent()
            val original = platform.drivers.single()
            original.loaded()
            initial.await()
            platform.foreground.value = false
            runCurrent()
            platform.foreground.value = true
            runCurrent()
            assertIs<MaxLoadState.Showing>(ad.state.value)
            original.dismiss()
            runCurrent()
            assertEquals(2, platform.drivers.size)
            platform.drivers.last().loaded()
            runCurrent()
            assertEquals(2, platform.drivers.size)
            assertEquals(request.networkExtras, platform.driverPlacements.last().networkExtras)
            assertEquals(request.localExtras, platform.driverPlacements.last().localExtras)
            assertIs<MaxLoadState.Ready>(ad.state.value)

            engine.updatePublisherId("other")
            platform.foreground.value = false
            runCurrent()
            platform.foreground.value = true
            runCurrent()
            assertEquals(3, platform.drivers.size)
            assertTrue(platform.driverPlacements.last().networkExtras.isEmpty())
            assertTrue(platform.driverPlacements.last().localExtras.isEmpty())
            coordinator.stop()
            ad.close()
        }
    }

    private suspend fun TestScope.checkWarmReload(cancel: Boolean = false, fail: Boolean = false) {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
        coordinator.start(backgroundScope) { true }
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
        if (cancel) ad.cancelPreload()
        if (fail) driver.displayFailed() else driver.dismiss()
        runCurrent()
        assertEquals(if (cancel || fail) 1 else 2, platform.drivers.size)
        assertFalse(engine.presentationBusy)
        coordinator.stop()
        ad.close()
    }

    @Test fun resolvedSystemTrackingStatusReleasesExpiredPromptWithoutACallback() = runTest {
        val platform = FakePlatform().apply { tracking = MaxTrackingAuthorization.NotDetermined; holdTracking = true }
        val engine = readyEngine(platform)
        assertEquals(MaxTrackingAuthorization.NotDetermined, engine.requestTrackingAuthorization())
        val late = checkNotNull(platform.trackingCallback)
        assertTrue(engine.presentationBusy)
        platform.tracking = MaxTrackingAuthorization.Denied
        assertFalse(engine.presentationBusy)
        platform.holdForm = true
        val form = async { engine.showPrivacyOptions() }
        runCurrent()
        late(MaxTrackingAuthorization.Denied)
        runCurrent()
        assertTrue(engine.presentationBusy)
        checkNotNull(platform.formCallback)(null)
        form.await()
        assertFalse(engine.presentationBusy)
    }

    @Test fun pooledLateRewardsStayBoundToEachTransactionAfterClose() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val units = listOf(placement, placement.copy(adUnitIds = MaxAdUnitIds("other", "other-ios")))
        val pool = MaxFullScreenPool(units.map { engine.fullScreen(MaxFormat.Rewarded, it, MaxPreloadPolicy()) {} })
        val preload = async { pool.preload() }
        runCurrent()
        platform.drivers.forEach { it.loaded() }
        val loaded = preload.await().map { checkNotNull(assertIs<MaxLoadState.Ready>(it).ad.instanceId) }
        val paid = mutableListOf<Long>()
        val subscription = engine.addRevenueListener { paid += checkNotNull(it.ad.instanceId) }
        val grants = mutableListOf<Pair<String, Long>>()
        platform.drivers.forEachIndexed { index, driver ->
            val transaction = "order-$index"
            val show = async {
                pool.show(MaxFullScreenShowOptions(customData = transaction)) { grants += transaction to it.amount }
            }
            runCurrent()
            assertEquals(transaction, driver.showOptions?.customData)
            driver.dismiss()
            assertEquals(null, assertIs<MaxShowResult.Dismissed>(show.await()).reward)
        }
        pool.close()
        val (first, second) = platform.drivers
        first.pay()
        second.reward()
        first.pay()
        second.reward()
        runCurrent()
        assertFalse(first.closed)
        assertFalse(second.closed)
        second.pay()
        first.reward()
        first.reward()
        second.pay()
        runCurrent()
        assertEquals(listOf("order-1" to 2L, "order-0" to 2L), grants)
        assertEquals(loaded, paid)
        assertTrue(platform.drivers.all { it.closed })
        subscription.close()
    }

    @Test fun identicalCreativesHaveDistinctRevenueIdentityAcrossAccounts() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val paid = mutableListOf<Long?>()
        val subscription = engine.addRevenueListener { paid += it.ad.instanceId }
        val loaded = mutableListOf<Long>()
        repeat(2) { index ->
            engine.updatePublisherId("account-$index")
            val load = async { ad.load() }
            runCurrent()
            val driver = platform.drivers.last()
            driver.loaded()
            val id = checkNotNull(assertIs<MaxLoadState.Ready>(load.await()).ad.instanceId)
            loaded += id
            val show = async { ad.show() }
            runCurrent()
            driver.dismiss()
            assertEquals(id, assertIs<MaxShowResult.Dismissed>(show.await()).ad.instanceId)
        }
        ad.close()
        platform.drivers.asReversed().forEach { it.pay() }
        runCurrent()
        assertEquals(2, loaded.distinct().size)
        assertEquals(loaded.reversed(), paid.toList())
        subscription.close()
    }

    @Test fun initializationWaitsForPrivacyChoiceEvenAfterSuccessfulRefresh() = runTest {
        for (allowed in listOf(true, false)) {
            val platform = FakePlatform().apply { consentAllowed = true }
            val engine = engine(platform)
            val consent = MaxConsentConfiguration()
            engine.refreshConsent(consent, true)
            platform.holdForm = true
            val privacy = async { engine.showPrivacyOptions() }
            runCurrent()
            val startup = async { engine.initialize(config.copy(consent = consent)) }
            runCurrent()
            assertEquals(0, platform.starts)
            assertFalse(startup.isCompleted)
            platform.consentAllowed = allowed
            checkNotNull(platform.formCallback)(null)
            privacy.await()
            runCurrent()
            assertEquals(2, platform.formShows)
            assertEquals(1, platform.updates)
            if (allowed) {
                assertEquals(1, platform.starts)
                platform.ready()
                assertIs<MaxInitializationState.Ready>(startup.await())
            } else {
                assertEquals(0, platform.starts)
                assertEquals(MaxAdErrorKind.Consent, assertIs<MaxInitializationState.Failed>(startup.await()).error.kind)
            }
        }
    }

    @Test fun privacyFormOpenedDuringHookDelaysNativeHandoff() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true }
        val engine = engine(platform)
        val gate = CompletableDeferred<Unit>()
        val options = MaxStartupOptions(suspendingInitializationHooks = listOf(
            MaxSuspendingInitializationHook { phase, _ -> if (phase == MaxInitializationPhase.BeforeSdk) gate.await() },
        ))
        val startup = async { engine.initialize(config.copy(consent = MaxConsentConfiguration()), options) }
        runCurrent()
        platform.holdForm = true
        val privacy = async { engine.showPrivacyOptions() }
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(0, platform.starts)
        platform.consentAllowed = false
        checkNotNull(platform.formCallback)(null)
        privacy.await()
        assertIs<MaxInitializationState.Failed>(startup.await())
        assertEquals(0, platform.starts)
    }

    @Test fun trackingCallerTimeoutKeepsUiExclusiveUntilNativeCompletion() = runTest {
        val platform = FakePlatform().apply { tracking = MaxTrackingAuthorization.NotDetermined; holdTracking = true }
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        val tracking = async { engine.requestTrackingAuthorization() }
        runCurrent()
        advanceTimeBy(61.seconds)
        assertEquals(MaxTrackingAuthorization.NotDetermined, tracking.await())
        assertTrue(engine.presentationBusy)
        assertEquals(MaxAdErrorKind.Busy, assertIs<MaxShowResult.Unavailable>(ad.show(1.seconds)).error.kind)
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertEquals(MaxTrackingAuthorization.NotDetermined, engine.requestTrackingAuthorization())
        assertEquals(1, platform.trackingPrompts)
        checkNotNull(platform.trackingCallback)(MaxTrackingAuthorization.Denied)
        runCurrent()
        assertFalse(engine.presentationBusy)
        ad.close()
    }

    @Test fun appOpenReleasesRefillObserverWhenHostFlowEnds() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad)
        val lifecycle = coordinator.start(backgroundScope, flowOf(true)) { true }
        runCurrent()
        platform.drivers.single().loaded()
        runCurrent()
        assertTrue(lifecycle.isCompleted)
        assertFalse(lifecycle.isCancelled)
        ad.close()
    }

    @Test fun appOpenRefillsAfterPrivacyFormBeforeFirstWarmReturn() = runTest {
        val platform = FakePlatform().apply {
            holdConsent = true
            consentAllowed = true
            holdForm = true
            foreground.value = true
        }
        val engine = engine(platform)
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val coordinator = MaxAppOpenCoordinator(ad, MaxAppOpenPolicy(minimumBackground = 0.seconds))
        coordinator.start(backgroundScope) { true }
        val startup = async {
            engine.initialize(config.copy(consent = MaxConsentConfiguration()), MaxStartupOptions(startFromStoredConsent = true))
        }
        runCurrent()
        platform.ready()
        startup.await()
        runCurrent()
        val cached = platform.drivers.single()
        cached.loaded()
        runCurrent()
        checkNotNull(platform.deferredConsent)(null)
        runCurrent()
        assertTrue(cached.closed)
        assertFalse(engine.canLoad)
        checkNotNull(platform.formCallback)(null)
        runCurrent()
        assertTrue(engine.canLoad)
        assertEquals(2, platform.drivers.size)
        val replacement = platform.drivers.last()
        replacement.loaded()
        runCurrent()
        assertIs<MaxLoadState.Ready>(ad.state.value)
        platform.foreground.value = false
        runCurrent()
        platform.foreground.value = true
        runCurrent()
        assertIs<MaxLoadState.Showing>(ad.state.value)
        replacement.dismiss()
        runCurrent()
        coordinator.stop()
        ad.close()
    }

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
        val current = assertIs<MaxLoadState.Ready>(ad.state.value).ad
        assertEquals(replacement, current.copy(instanceId = null))
        assertTrue(current.instanceId != null && current.instanceId != assertIs<MaxLoadState.Ready>(loading.await()).ad.instanceId)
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
        assertEquals(current.instanceId, delivered.single().ad.instanceId)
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
    fun throwingListenersDoNotInterruptRewardDeliveryOrPresentationCleanup() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        var callbacks = 0
        var rewardEvents = 0
        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy()) { event ->
            if (event is MaxAdEvent.RewardEarned) rewardEvents++
            error("Host event listener failed")
        }
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        assertIs<MaxLoadState.Ready>(load.await())
        val show = async {
            ad.show(MaxFullScreenShowOptions()) {
                callbacks++
                error("Host reward listener failed")
            }
        }
        runCurrent()
        driver.reward()
        driver.reward()
        driver.dismiss()
        assertEquals(MaxReward(2, "coin"), assertIs<MaxShowResult.Dismissed>(show.await()).reward)
        assertEquals(1, callbacks)
        assertEquals(1, rewardEvents)
        assertEquals(null, engine.showing)
        driver.pay()
        ad.close()
        assertTrue(driver.closed)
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
        assertEquals(info, finished.single { it.result == MaxLoadResult.Loaded }.ad?.copy(instanceId = null))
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
            assertTrue(driver.closed)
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

    @Test fun openControllerRetiresLateCallbacksEvenWithoutAnotherLoad() = runTest {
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
            assertTrue(old.closed)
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
            assertTrue(grants.isEmpty())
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

    @Test fun simultaneousInfoTimeoutAndCallbackCannotOpenAnUnownedForm() = runTest {
        val platform = FakePlatform().apply { holdConsent = true; holdForm = true }
        val engine = engine(platform)
        // Put the native callback ahead of the watchdog, with its main-thread handler behind it.
        launch {
            delay(MaxCallbackTimeouts.consentInfo)
            checkNotNull(platform.deferredConsent)(null)
        }
        val request = async { engine.refreshConsent(MaxConsentConfiguration(), true) }
        runCurrent()
        advanceTimeBy(MaxCallbackTimeouts.consentInfo)
        runCurrent()
        assertTrue(request.isCompleted)
        assertEquals(MaxAdErrorKind.Timeout, request.await().error?.kind)
        assertEquals(0, platform.formShows)
        assertFalse(engine.presentationBusy)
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

    @Test fun cancelledPrivacyOptionsCannotRestoreLoadPermissionWithoutDismissal() = runTest {
        val platform = FakePlatform().apply { holdForm = true; consentAllowed = true }
        val engine = readyEngine(platform)
        val first = async { engine.showPrivacyOptions() }
        runCurrent()
        val oldCallback = checkNotNull(platform.formCallback)
        advanceTimeBy(100.seconds)
        first.cancelAndJoin()
        advanceTimeBy(201.seconds)
        runCurrent()
        assertTrue(engine.presentationBusy)
        assertFalse(engine.canLoad)
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        oldCallback(null)
        runCurrent()
        assertFalse(engine.presentationBusy)
        assertTrue(engine.canLoad)

        val second = async { engine.showPrivacyOptions() }
        runCurrent()
        oldCallback(null)
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertFalse(second.isCompleted)
        checkNotNull(platform.formCallback)(null)
        second.await()
    }

    @Test fun directUmpKeepsPresentationExclusiveUntilTheCancelledFormReportsItsChoice() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true }
        val engine = engine(platform)
        val start = async { engine.initialize(config.copy(consent = MaxConsentConfiguration())) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(start.await())
        platform.holdForm = true
        val first = async { engine.showPrivacyOptions() }
        runCurrent()
        assertTrue(engine.presentationBusy)
        assertFalse(engine.canLoad)
        first.cancelAndJoin()
        advanceTimeBy(301.seconds)
        runCurrent()
        assertTrue(engine.presentationBusy)
        assertFalse(engine.canLoad)
        platform.consentAllowed = false
        checkNotNull(platform.formCallback)(null)
        runCurrent()
        assertFalse(engine.presentationBusy)
        assertFalse(engine.canLoad)
    }

    @Test fun managedStartupRechecksHostAfterSuspendingHookAndCanRetry() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val gate = CompletableDeferred<Unit>()
        val options = MaxStartupOptions(
            managedConsent = MaxManagedConsent("https://example.com/privacy"),
            suspendingInitializationHooks = listOf(MaxSuspendingInitializationHook { phase, _ ->
                if (phase == MaxInitializationPhase.BeforeSdk) gate.await()
            }),
        )
        val start = backgroundScope.async { engine.initialize(config, options) }
        runCurrent()
        platform.host = false
        gate.complete(Unit)
        advanceTimeBy(3.seconds)
        runCurrent()
        assertEquals(0, platform.starts)
        assertTrue(start.isCompleted)
        assertEquals(MaxAdErrorKind.NoHost, assertIs<MaxInitializationState.Failed>(start.await()).error.kind)
        assertFalse(engine.presentationBusy)
        platform.host = true
        val retry = async { engine.initialize(config, options) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(retry.await())
        assertEquals(1, platform.starts)
    }

    @Test fun cancellingAllTrackingWaitersBeforeForegroundDoesNotLaunchAPrompt() = runTest {
        val platform = FakePlatform().apply {
            host = false
            tracking = MaxTrackingAuthorization.NotDetermined
            holdTracking = true
        }
        val engine = engine(platform)
        val waiter = async { engine.requestTrackingAuthorization() }
        runCurrent()
        assertTrue(engine.presentationBusy)
        waiter.cancelAndJoin()
        runCurrent()
        platform.host = true
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(0, platform.trackingPrompts)
        assertFalse(engine.presentationBusy)

        platform.host = false
        val first = async { engine.requestTrackingAuthorization() }
        val second = async { engine.requestTrackingAuthorization() }
        runCurrent()
        first.cancelAndJoin()
        platform.host = true
        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(1, platform.trackingPrompts)
        checkNotNull(platform.trackingCallback)(MaxTrackingAuthorization.Denied)
        assertEquals(MaxTrackingAuthorization.Denied, second.await())
        assertFalse(engine.presentationBusy)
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

    @Test fun cancelledRefillAndPublisherChangeKeepTheOriginalDelivery() = runTest {
        for (changePublisher in listOf(false, true)) {
            val platform = FakePlatform()
            val engine = readyEngine(platform)
            val events = mutableListOf<MaxAdEvent>()
            val grants = mutableListOf<String>()
            val revenue = mutableListOf<MaxAdEvent.Paid>()
            val subscription = engine.addRevenueListener(revenue::add)
            val ad = engine.fullScreen(MaxFormat.Rewarded, placement,
                MaxPreloadPolicy(reloadAfterDisplay = true), onEvent = events::add)
            val load = async { ad.load() }
            runCurrent()
            val first = platform.drivers.single()
            first.loaded()
            load.await()
            val show = async { ad.show(MaxFullScreenShowOptions()) { grants += "original" } }
            runCurrent()
            first.dismiss()
            show.await()
            advanceTimeBy(100)
            assertEquals(2, platform.drivers.size)
            if (changePublisher) engine.updatePublisherId("new-account") else ad.cancelPreload()
            assertTrue(platform.drivers.last().closed)
            assertFalse(first.closed)
            repeat(2) {
                first.reward()
                first.pay()
            }
            runCurrent()
            assertEquals(listOf("original"), grants)
            assertEquals(1, revenue.size)
            assertEquals(1, events.filterIsInstance<MaxAdEvent.RewardEarned>().size)
            assertTrue(first.closed)
            subscription.close()
            ad.close()
        }
    }

    @Test fun revenueListenerSurvivesSlowDiagnosticsAndThrowingListener() = runTest {
        val engine = readyEngine(FakePlatform())
        val hold = CompletableDeferred<Unit>()
        val received = mutableListOf<MaxAdEvent>()
        backgroundScope.launch {
            engine.events.collect {
                received.add(it)
                hold.await()
            }
        }
        val broken = engine.addRevenueListener { error("listener failed") }
        val paid = mutableListOf<MaxAdEvent.Paid>()
        val listener = engine.addRevenueListener(paid::add)
        runCurrent()
        engine.emit(MaxAdEvent.Loaded("slot", info))
        runCurrent()
        repeat(64) { engine.emit(MaxAdEvent.Loaded("slot", info)) }
        engine.emit(MaxAdEvent.Paid("slot", info, MaxAdValue(1, MaxRevenuePrecision.Exact)))
        assertEquals(1, paid.size)
        hold.complete(Unit)
        runCurrent()
        assertEquals(paid.single(), received.filterIsInstance<MaxAdEvent.Paid>().single())
        broken.close()
        listener.close()
    }

    @Test fun synchronousStartFailureCanRetryWithCorrectedConfiguration() = runTest {
        val platform = FakePlatform().apply { rejectStart = true }
        val engine = engine(platform)
        assertEquals(MaxAdErrorKind.Configuration, assertIs<MaxInitializationState.Failed>(engine.initialize(config)).error.kind)
        platform.rejectStart = false
        val retry = async { engine.initialize(config.copy(sdkKey = "corrected")) }
        runCurrent()
        assertEquals(2, platform.starts)
        platform.ready()
        assertIs<MaxInitializationState.Ready>(retry.await())
    }

    @Test fun privacyFormsAndTrackingExcludeFullScreenInBothDirections() = runTest {
        val platform = FakePlatform().apply {
            consentAllowed = true
            holdTracking = true
            tracking = MaxTrackingAuthorization.NotDetermined
        }
        val engine = engine(platform)
        val startup = async { engine.initialize(config.copy(consent = MaxConsentConfiguration())) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(startup.await())
        val initialForms = platform.formShows
        platform.holdForm = true
        val ad = engine.fullScreen(MaxFormat.AppOpen, placement, MaxPreloadPolicy()) {}
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        val privacy = async { engine.showPrivacyOptions() }
        runCurrent()
        assertFalse(engine.canLoad)
        assertEquals(MaxAdErrorKind.Busy, assertIs<MaxShowResult.Unavailable>(ad.show(1.seconds)).error.kind)
        assertEquals(null, driver.showOptions)
        engine.requestTrackingAuthorization()
        assertEquals(0, platform.trackingPrompts)
        checkNotNull(platform.formCallback)(null)
        privacy.await()
        assertTrue(engine.canLoad)
        val reload = async { ad.load() }
        runCurrent()
        val current = platform.drivers.last()
        current.loaded()
        reload.await()
        val tracking = async { engine.requestTrackingAuthorization() }
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertEquals(MaxAdErrorKind.Busy, assertIs<MaxShowResult.Unavailable>(ad.show(1.seconds)).error.kind)
        checkNotNull(platform.trackingCallback)(MaxTrackingAuthorization.NotDetermined)
        tracking.await()
        val show = async { ad.show() }
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        assertEquals(MaxAdErrorKind.Busy, engine.refreshConsent(MaxConsentConfiguration(), true).error?.kind)
        engine.requestTrackingAuthorization()
        assertEquals(initialForms + 1, platform.formShows)
        assertEquals(1, platform.trackingPrompts)
        current.dismiss()
        show.await()
        ad.close()
    }

    @Test fun cancelledConsentCallerCannotReleaseThePresentationSlotEarly() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true }
        val engine = readyEngine(platform)
        platform.holdForm = true
        val form = async { engine.refreshConsent(MaxConsentConfiguration(), present = true) }
        runCurrent()
        form.cancel()
        runCurrent()
        assertTrue(engine.presentationBusy)
        assertFalse(engine.canLoad)
        checkNotNull(platform.formCallback)(null)
        runCurrent()
        assertFalse(engine.presentationBusy)
        assertTrue(engine.canLoad)
    }

    @Test fun managedConsentReservesUiUntilTheNativeCallback() = runTest {
        val platform = FakePlatform().apply { tracking = MaxTrackingAuthorization.NotDetermined }
        val engine = engine(platform)
        val startup = async {
            engine.initialize(config, MaxStartupOptions(managedConsent = MaxManagedConsent("https://example.com/privacy")))
        }
        runCurrent()
        assertEquals(MaxAdErrorKind.Busy, engine.showPrivacyOptions().error?.kind)
        engine.requestTrackingAuthorization()
        assertEquals(0, platform.trackingPrompts)
        platform.ready()
        assertIs<MaxInitializationState.Ready>(startup.await())
        engine.requestTrackingAuthorization()
        assertEquals(1, platform.trackingPrompts)
        assertFalse(engine.presentationBusy)
    }

    @Test fun missingOrTransientNativeStateCannotUnlockAnActivePresentation() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val ad = engine.fullScreen(MaxFormat.Interstitial, placement, MaxPreloadPolicy()) {}
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        val showing = async { ad.show() }
        runCurrent()
        advanceTimeBy(125.seconds)
        assertTrue(engine.presentationBusy)
        driver.isShowing = false
        advanceTimeBy(6.seconds)
        driver.isShowing = true
        advanceTimeBy(3.seconds)
        assertFalse(showing.isCompleted)
        assertTrue(engine.presentationBusy)
        driver.dismiss()
        assertIs<MaxShowResult.Dismissed>(showing.await())
        assertFalse(engine.presentationBusy)
        ad.close()
    }

    @Test fun missingDismissalRecoversOnlyAfterNativePresentationEnds() = runTest {
        val platform = FakePlatform()
        val engine = readyEngine(platform)
        val events = mutableListOf<MaxAdEvent>()
        val ad = engine.fullScreen(MaxFormat.Rewarded, placement, MaxPreloadPolicy(), onEvent = events::add)
        val load = async { ad.load() }
        runCurrent()
        val driver = platform.drivers.single()
        driver.loaded()
        load.await()
        driver.isShowing = true
        assertEquals(MaxAdErrorKind.Timeout, assertIs<MaxShowResult.Unavailable>(ad.show(2.seconds)).error.kind)
        ad.close()
        advanceTimeBy(180.seconds)
        assertTrue(engine.showing === ad)
        driver.isShowing = false
        advanceTimeBy(15.seconds)
        runCurrent()
        assertEquals(null, engine.showing)
        assertEquals(MaxLoadState.Closed, ad.state.value)
        driver.reward()
        driver.pay()
        driver.dismiss()
        runCurrent()
        assertEquals(1, events.filterIsInstance<MaxAdEvent.RewardEarned>().size)
        assertEquals(1, events.filterIsInstance<MaxAdEvent.Paid>().size)
        assertTrue(events.none { it is MaxAdEvent.Dismissed })
        assertEquals(MaxAdErrorKind.Timeout, events.filterIsInstance<MaxAdEvent.DisplayFailed>().single().error.kind)
    }

    internal class FakePlatform(private val resolveUnit: (MaxAdUnitIds) -> String = MaxAdUnitIds::requireAndroid) : MaxPlatform {
        override val foreground = MutableStateFlow(false)
        var starts = 0
        var rejectStart = false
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
        var lastHasConsent: Boolean? = null
        var lastDoNotSell: Boolean? = null
        var failAfterPrivacyWrite = false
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
            check(!rejectStart)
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
        var nativePublisher: String? = null
        var rejectPublisher = false
        override fun setPublisherId(id: String?) {
            check(!rejectPublisher)
            nativePublisher = id
        }
        override fun privacySnapshot() = MaxPrivacy(lastHasConsent, lastDoNotSell)
        override fun setPrivacy(privacy: MaxPrivacy) {
            privacyApplied = true
            privacy.hasUserConsent?.let { lastHasConsent = it }
            check(!failAfterPrivacyWrite)
            privacy.doNotSell?.let { lastDoNotSell = it }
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

    internal class FakeDriver(
        private val id: String,
        private val callback: (MaxAdEvent) -> Unit,
        val reloadExpired: (MaxAdInfo) -> Unit,
    ) : MaxFullScreenDriver {
        private var ready = false
        var closed = false
        var onClose: (() -> Unit)? = null
        override var isShowing: Boolean? = null
        override val isReady: Boolean get() = ready
        override suspend fun load() = Unit
        var showOptions: MaxFullScreenShowOptions? = null
        var canShow = true
        override fun show() = canShow
        override fun show(options: MaxFullScreenShowOptions): Boolean {
            showOptions = options
            return canShow
        }
        override fun close() {
            closed = true
            onClose?.invoke()
        }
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

    internal companion object {
        val config = MaxConfiguration("test-key", consent = MaxConsentConfiguration(MaxConsentMode.AppManaged))
        val placement = MaxPlacement("slot", MaxAdUnitIds("android-unit", "ios-unit"))
        val info = MaxAdInfo("unit", "test network", null, null, null, null)
    }
}
