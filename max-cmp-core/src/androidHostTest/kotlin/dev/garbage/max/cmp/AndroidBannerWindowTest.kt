@file:OptIn(MaxPlatformViewApi::class)

package dev.garbage.max.cmp

import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidBannerWindowTest {
    private val main = shadowOf(Looper.getMainLooper())
    private val dispatcher = Dispatchers.Main.immediate

    @Test fun removingAChildWhileTheActivityRemainsVisibleStopsItsBanner() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val parent = FrameLayout(activity.get())
            activity.get().setContentView(parent)
            main.idle()
            assertTrue(parent.isAttachedToWindow && parent.isShown)
            val changes = mutableListOf<Boolean>()
            val banner = object : AndroidBannerWindow(activity.get()) {
                override fun onBannerWindowChanged(visible: Boolean) { changes += visible }
            }
            fun attachInVisibleWindow() {
                parent.addView(banner)
                main.idle()
                assertTrue(banner.isAttachedToWindow && banner.isShown)
                // Robolectric can report GONE for the window of a resumed Activity.
                // Send an explicit window event through the real ViewGroup hierarchy.
                parent.dispatchWindowVisibilityChanged(View.VISIBLE)
                assertTrue(banner.bannerWindowVisible)
            }
            attachInVisibleWindow()
            parent.dispatchWindowVisibilityChanged(View.GONE)
            assertFalse(banner.bannerWindowVisible)
            parent.dispatchWindowVisibilityChanged(View.VISIBLE)
            assertTrue(banner.bannerWindowVisible)
            parent.removeView(banner)
            main.idle()
            assertTrue(parent.isAttachedToWindow && parent.isShown)
            assertFalse(banner.isAttachedToWindow)
            assertFalse(banner.bannerWindowVisible)
            attachInVisibleWindow()
            assertEquals(listOf(true, false, true, false, true), changes)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun hiddenFramesCannotAdmitAQueuedRefreshOnMain() {
        for (start in listOf(CoroutineStart.UNDISPATCHED, CoroutineStart.DEFAULT)) {
            val scope = CoroutineScope(dispatcher)
            val sequence = mutableListOf<String>()
            val controller = MaxBannerController(
                create = { _, _, _ -> Driver(sequence) }, onEvent = {},
                permission = MutableStateFlow(true), inventoryRevision = MutableStateFlow(0L),
            )
            controller.bind(MaxEngineTest.placement, MaxBannerConfiguration(refresh = MaxBannerRefresh.Manual))
            scope.launch(start = CoroutineStart.UNDISPATCHED) { controller.enqueueRefresh() }
            main.idle()
            scope.launch(start = start) {
                sequence += "show"
                controller.setVisible(true)
                yield()
                sequence += "hide"
                controller.setVisible(false)
                sequence += "hidden"
            }
            main.idle()
            assertFalse(sequence.indexOf("load") > sequence.indexOf("hide"), sequence.toString())
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                controller.setVisible(true)
                controller.close()
            }
            main.idle()
            scope.cancel()
        }
    }

    @Test fun loadResultsCannotCrossPublisherChangesOnMain() {
        for (start in listOf(CoroutineStart.UNDISPATCHED, CoroutineStart.DEFAULT)) {
            val platform = MaxEngineTest.FakePlatform()
            val engine = MaxEngine({ platform }, dispatcher)
            try {
                engine.scope.launch { engine.initialize(MaxEngineTest.config) }
                main.idle()
                platform.ready()
                main.idle()
                assertTrue(engine.canLoad)
                val events = mutableListOf<MaxAdEvent>()
                lateinit var callback: (MaxAdEvent) -> Unit
                val controller = MaxBannerController(
                    create = { _, _, event -> callback = event; Driver() },
                    onEvent = events::add, permission = engine.canRequestAds, inventoryRevision = engine.inventoryRevision,
                    inventoryChanging = { engine.inventoryChanging },
                )
                controller.bind(MaxEngineTest.placement, MaxBannerConfiguration())
                engine.scope.launch(start = CoroutineStart.UNDISPATCHED) { controller.load() }
                main.idle()
                engine.scope.launch(start = start) {
                    engine.updatePublisherId("next")
                    callback(MaxAdEvent.Loaded("slot", MaxEngineTest.info))
                }
                main.idle()
                assertTrue(events.none { it is MaxAdEvent.Loaded })
                assertEquals(MaxLoadState.Closed, controller.state.value)
            } finally {
                engine.scope.cancel()
            }
        }
    }

    private class Driver(private val sequence: MutableList<String> = mutableListOf()) : MaxBannerHandle<Any> {
        override val view = Any()
        override fun preload(): Boolean {
            sequence += "load"
            return true
        }
        override fun setVisible(visible: Boolean) { sequence += "handle=$visible" }
        override fun refresh() = Unit
        override fun close() = Unit
    }
}
