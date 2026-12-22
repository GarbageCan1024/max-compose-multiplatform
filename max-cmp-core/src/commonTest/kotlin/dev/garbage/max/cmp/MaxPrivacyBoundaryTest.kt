package dev.garbage.max.cmp

import dev.garbage.max.cmp.MaxEngineTest.FakePlatform
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MaxPrivacyBoundaryTest {
    private val config = MaxEngineTest.config
    private val direct = config.copy(consent = MaxConsentConfiguration())

    private fun TestScope.engine(platform: FakePlatform) =
        MaxEngine({ platform }, StandardTestDispatcher(testScheduler), testScheduler.timeSource)

    @Test fun inventoryObserverCanLoadWithCommittedPublisherAfterUpdateAndClear() = runTest {
        val platform = FakePlatform()
        val engine = MaxEngine({ platform }, UnconfinedTestDispatcher(testScheduler), testScheduler.timeSource)
        try {
            val start = async { engine.initialize(config) }
            runCurrent()
            platform.ready()
            assertIs<MaxInitializationState.Ready>(start.await())
            engine.updatePublisherId("old")
            val ad = engine.fullScreen(MaxFormat.Rewarded, MaxEngineTest.placement, MaxPreloadPolicy()) {}
            for (next in listOf("new", null)) {
                val revision = engine.inventoryRevision.value
                val load = engine.scope.async(start = CoroutineStart.UNDISPATCHED) {
                    engine.inventoryRevision.first { it != revision }
                    val extras = engine.publisherInfo.value.userIdentifier?.let { mapOf("publisher" to it) }.orEmpty()
                    ad.load(MaxFullScreenRequest(networkExtras = extras))
                }
                engine.scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.updatePublisherId(next) }
                runCurrent()
                assertEquals(revision + 1, engine.inventoryRevision.value)
                assertEquals(next, platform.nativePublisher)
                assertEquals(next, platform.driverPlacements.last().networkExtras["publisher"])
                platform.drivers.last().loaded()
                assertIs<MaxLoadState.Ready>(load.await())
            }
            assertEquals(2, platform.drivers.size)
            ad.close()
        } finally {
            engine.scope.cancel()
        }
    }

    @Test fun revocationObserverCannotPresentAPreviouslyLoadedAd() = runTest {
        val platform = FakePlatform().apply { consentAllowed = true }
        val engine = MaxEngine({ platform }, UnconfinedTestDispatcher(testScheduler), testScheduler.timeSource)
        try {
            val start = async { engine.initialize(direct) }
            runCurrent()
            platform.ready()
            assertIs<MaxInitializationState.Ready>(start.await())
            val ad = engine.fullScreen(MaxFormat.Interstitial, MaxEngineTest.placement, MaxPreloadPolicy()) {}
            val load = async { ad.load() }
            runCurrent()
            val driver = platform.drivers.single()
            driver.loaded()
            assertIs<MaxLoadState.Ready>(load.await())
            val result = engine.scope.async(start = CoroutineStart.UNDISPATCHED) {
                engine.consent.first { !it.canRequestAds }
                assertFalse(engine.canRequestAds.value)
                ad.show()
            }
            platform.consentAllowed = false
            engine.refreshConsent(direct.consent, false)
            runCurrent()
            assertNull(driver.showOptions)
            assertIs<MaxShowResult.Unavailable>(result.await())
            assertFalse(engine.presentationBusy)
            ad.close()
        } finally {
            engine.scope.cancel()
        }
    }

    @Test fun failureObserverCanImmediatelyRetryRejectedInitialization() = runTest {
        val platform = FakePlatform().apply { rejectStart = true }
        val engine = MaxEngine({ platform }, UnconfinedTestDispatcher(testScheduler), testScheduler.timeSource)
        try {
            val retry = engine.scope.async(start = CoroutineStart.UNDISPATCHED) {
                engine.state.first { it is MaxInitializationState.Failed }
                platform.rejectStart = false
                engine.initialize(config)
            }
            assertIs<MaxInitializationState.Failed>(engine.initialize(config))
            runCurrent()
            assertEquals(2, platform.starts)
            platform.ready()
            assertIs<MaxInitializationState.Ready>(retry.await())
            assertTrue(engine.canLoad)
        } finally {
            engine.scope.cancel()
        }
    }

    @Test fun synchronousPublisherAndRevisionObserversCannotShowOldInventory() = runTest {
        for (observePublisher in listOf(true, false)) {
            val platform = FakePlatform()
            val engine = MaxEngine({ platform }, UnconfinedTestDispatcher(testScheduler), testScheduler.timeSource)
            try {
                val start = async { engine.initialize(config) }
                runCurrent()
                platform.ready()
                start.await()
                val ad = engine.fullScreen(MaxFormat.Rewarded, MaxEngineTest.placement, MaxPreloadPolicy()) {}
                val request = async { ad.load() }
                runCurrent()
                val driver = platform.drivers.single()
                driver.loaded()
                assertIs<MaxLoadState.Ready>(request.await())
                val revision = engine.inventoryRevision.value
                var result: MaxShowResult? = null
                engine.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    if (observePublisher) {
                        engine.publisherInfo.collect { if (it.userIdentifier == "next") result = ad.show() }
                    } else {
                        engine.inventoryRevision.collect { if (it != revision) result = ad.show() }
                    }
                }
                engine.scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.updatePublisherId("next") }
                runCurrent()
                assertNull(driver.showOptions)
                assertIs<MaxShowResult.Unavailable>(result)
                assertFalse(engine.presentationBusy)
                ad.close()
            } finally {
                engine.scope.cancel()
            }
        }
    }

    @Test fun logoutDuringRevisionNotificationCannotBeOverwrittenByTheOriginalAccountChange() = runTest {
        val platform = FakePlatform()
        val engine = MaxEngine({ platform }, UnconfinedTestDispatcher(testScheduler), testScheduler.timeSource)
        try {
            val start = async { engine.initialize(config) }
            runCurrent()
            platform.ready()
            start.await()
            val revision = engine.inventoryRevision.value
            var signedOut = false
            engine.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                engine.inventoryRevision.collect {
                    if (it == revision + 1) {
                        engine.updatePublisherId(null)
                        signedOut = true
                    }
                }
            }
            engine.scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.updatePublisherId("next") }
            runCurrent()
            assertTrue(signedOut)
            assertNull(engine.publisherInfo.value.userIdentifier)
            assertNull(platform.nativePublisher)
            assertEquals(revision + 2, engine.inventoryRevision.value)
        } finally {
            engine.scope.cancel()
        }
    }

    @Test fun defaultStartupCannotUseCachedPermissionAfterInfoTimeoutOrMissingPresenter() = runTest {
        for (failure in listOf(MaxAdErrorKind.Timeout, MaxAdErrorKind.NoHost)) {
            val platform = FakePlatform().apply { consentAllowed = true; holdConsent = true }
            val engine = engine(platform)
            val start = async { engine.initialize(direct) }
            runCurrent()
            if (failure == MaxAdErrorKind.NoHost) {
                platform.host = false
                checkNotNull(platform.deferredConsent)(null)
            }
            advanceTimeBy(21.seconds)
            runCurrent()
            assertEquals(0, platform.starts)
            assertEquals(failure, assertIs<MaxInitializationState.Failed>(start.await()).error.kind)
            assertFalse(engine.canLoad)
            platform.host = true
            platform.holdConsent = false
            val retry = async { engine.initialize(direct) }
            runCurrent()
            assertEquals(1, platform.formShows)
            platform.ready()
            assertIs<MaxInitializationState.Ready>(retry.await())
        }
    }

    @Test fun cancellingTheLastInitializerPreventsALatePromptButNotAnotherCallersStartup() = runTest {
        for (joined in listOf(false, true)) {
            val platform = FakePlatform().apply { consentAllowed = true; holdConsent = true }
            val engine = engine(platform)
            val first = async { engine.initialize(direct) }
            val second = if (joined) async { engine.initialize(direct) } else null
            runCurrent()
            first.cancelAndJoin()
            checkNotNull(platform.deferredConsent)(null)
            runCurrent()
            assertEquals(if (joined) 1 else 0, platform.formShows)
            assertEquals(if (joined) 1 else 0, platform.starts)
            if (second != null) {
                platform.ready()
                assertIs<MaxInitializationState.Ready>(second.await())
            } else {
                assertFalse(engine.canLoad)
                assertIs<MaxInitializationState.Failed>(engine.state.value)
            }
        }
    }

    @Test fun rejectedStartupDoesNotPublishFailedAccountAndRestoresBothNativeValues() = runTest {
        val platform = FakePlatform().apply {
            rejectStart = true
            lastHasConsent = false
            lastDoNotSell = true
        }
        val engine = engine(platform)
        val first = config.copy(publisher = MaxPublisherInfo("first"), privacy = MaxPrivacy(true, false))
        assertIs<MaxInitializationState.Failed>(engine.initialize(first))
        assertNull(engine.publisherInfo.value.userIdentifier)
        assertEquals(MaxPrivacy(false, true), platform.privacySnapshot())
        platform.rejectStart = false
        val retry = async { engine.initialize(config.copy(publisher = MaxPublisherInfo("second"))) }
        runCurrent()
        platform.ready()
        retry.await()
        assertEquals("second", engine.publisherInfo.value.userIdentifier)
        assertEquals(MaxPrivacy(false, true), platform.privacySnapshot())
    }

    @Test fun retryCannotInheritANativeValueThatWasPreviouslyUnset() = runTest {
        val platform = FakePlatform().apply { rejectStart = true }
        val engine = engine(platform)
        val requested = config.copy(privacy = MaxPrivacy(true), publisher = MaxPublisherInfo("first"))
        assertIs<MaxInitializationState.Failed>(engine.initialize(requested))
        assertNull(engine.publisherInfo.value.userIdentifier)
        platform.rejectStart = false
        val retry = config.copy(publisher = MaxPublisherInfo("second"))
        val error = assertIs<MaxInitializationState.Failed>(engine.initialize(retry)).error
        assertTrue(error.message.contains("hasUserConsent"))
        assertEquals(1, platform.starts)
        val repaired = async { engine.initialize(retry.copy(privacy = MaxPrivacy(false))) }
        runCurrent()
        platform.ready()
        assertIs<MaxInitializationState.Ready>(repaired.await())
        assertEquals(false, platform.lastHasConsent)
        assertTrue(engine.canLoad)
    }

    @Test fun rejectedPublisherAndRollbackBlockLoadsUntilTheOriginalIdIsReapplied() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val start = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        start.await()
        engine.updatePublisherId("original")
        platform.rejectPublisher = true
        val attempt = MaxRequestSettings(publisher = MaxPublisherIdUpdate("second"), muted = true)
        val failure = assertIs<MaxRequestSettingsResult.Failed>(engine.updateRequestSettings(attempt))
        assertTrue(failure.error.message.contains("publisher ID"))
        assertFalse(engine.canLoad)
        assertFalse(platform.muted)
        assertEquals("original", engine.publisherInfo.value.userIdentifier)
        platform.rejectPublisher = false
        engine.updatePrivacy(MaxPrivacy(false))
        assertFalse(engine.canLoad)
        engine.updatePublisherId("original")
        assertEquals("original", platform.nativePublisher)
        assertTrue(engine.canLoad)
    }

    @Test fun partialNativeWriteCannotMakeRestoreLookSuccessfulWhileLeavingConsentEnabled() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val start = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        start.await()
        val original = MaxRequestSettings(privacy = MaxPrivacy(false, true))
        engine.updateRequestSettings(original)
        platform.failAfterPrivacyWrite = true
        val failure = engine.updateRequestSettings(MaxRequestSettings(privacy = MaxPrivacy(true, false)))
        assertIs<MaxRequestSettingsResult.Failed>(failure)
        platform.failAfterPrivacyWrite = false
        assertIs<MaxRequestSettingsResult.Applied>(engine.updateRequestSettings(original))
        assertEquals(original.privacy, platform.privacySnapshot())
        assertTrue(engine.canLoad)
    }

    @Test fun indeterminatePartialWriteSuspendsPermissionUntilExplicitRepair() = runTest {
        val platform = FakePlatform()
        val engine = engine(platform)
        val start = async { engine.initialize(config) }
        runCurrent()
        platform.ready()
        start.await()
        platform.failAfterPrivacyWrite = true
        val failure = engine.updateRequestSettings(MaxRequestSettings(privacy = MaxPrivacy(true, true)))
        assertIs<MaxRequestSettingsResult.Failed>(failure)
        assertFalse(engine.canLoad)
        platform.failAfterPrivacyWrite = false
        engine.updatePublisherId("next")
        assertFalse(engine.canLoad)
        engine.updatePrivacy(MaxPrivacy(false))
        assertTrue(engine.canLoad)
        assertEquals(false, platform.lastHasConsent)
    }
}
