package dev.garbage.max.cmp

import android.os.Looper
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidInventoryObserverTest {
    @Test fun mainThreadRevisionObserverUsesTheNewNativePublisherForItsFirstRequest() {
        val platform = MaxEngineTest.FakePlatform()
        val engine = MaxEngine({ platform }, Dispatchers.Main.immediate)
        val main = shadowOf(Looper.getMainLooper())
        try {
            engine.scope.launch { engine.initialize(MaxEngineTest.config) }
            main.idle()
            platform.ready()
            main.idle()
            assertTrue(engine.canLoad)
            lateinit var ad: MaxFullScreenAd
            engine.scope.launch {
                engine.updatePublisherId("old")
                ad = engine.fullScreen(MaxFormat.Interstitial, MaxEngineTest.placement, MaxPreloadPolicy()) {}
                val revision = engine.inventoryRevision.value
                engine.inventoryRevision.first { it != revision }
                val id = checkNotNull(engine.publisherInfo.value.userIdentifier)
                ad.load(MaxFullScreenRequest(networkExtras = mapOf("publisher" to id)))
            }
            main.idle()
            engine.scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.updatePublisherId("new") }
            main.idle()
            assertEquals("new", platform.nativePublisher)
            assertEquals(platform.nativePublisher, platform.driverPlacements.single().networkExtras["publisher"])
            engine.scope.launch { ad.close() }
            main.idle()
        } finally {
            engine.scope.cancel()
        }
    }

    @Test fun immediateCollectorsCannotShowThePreviousAccountsCreative() {
        for (change in Change.entries) {
            val platform = MaxEngineTest.FakePlatform()
            val engine = MaxEngine({ platform }, Dispatchers.Main.immediate)
            val main = shadowOf(Looper.getMainLooper())
            try {
                val initialization = engine.scope.async { engine.initialize(MaxEngineTest.config) }
                main.idle()
                platform.ready()
                main.idle()
                assertTrue(initialization.isCompleted)
                lateinit var ad: MaxFullScreenAd
                engine.scope.launch {
                    ad = engine.fullScreen(MaxFormat.Rewarded, MaxEngineTest.placement, MaxPreloadPolicy()) {}
                    ad.load()
                }
                main.idle()
                val driver = platform.drivers.single()
                driver.loaded()
                main.idle()
                assertIs<MaxLoadState.Ready>(ad.state.value)
                val revision = engine.inventoryRevision.value
                var result: MaxShowResult? = null
                engine.scope.launch {
                    if (change == Change.Publisher) {
                        engine.publisherInfo.collect { if (it.userIdentifier == "next") result = ad.show() }
                    } else {
                        engine.inventoryRevision.collect { if (it != revision) result = ad.show() }
                    }
                }
                main.idle()
                engine.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    when (change) {
                        Change.Publisher -> engine.updatePublisherId("next")
                        Change.Privacy -> engine.updatePrivacy(MaxPrivacy(false))
                        Change.Batch -> engine.updateRequestSettings(MaxRequestSettings(publisher = MaxPublisherIdUpdate("next")))
                    }
                }
                main.idle()
                assertNull(driver.showOptions, change.name)
                assertFalse(engine.presentationBusy)
                assertIs<MaxShowResult.Unavailable>(result)
            } finally {
                engine.scope.cancel()
            }
        }
    }

    private enum class Change { Publisher, Privacy, Batch }
}
