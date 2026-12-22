package dev.garbage.max.cmp.compose

import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.MaxAdEvent
import dev.garbage.max.cmp.MaxAdManager
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxBannerConfiguration
import dev.garbage.max.cmp.MaxBannerControl
import dev.garbage.max.cmp.MaxLoadState
import dev.garbage.max.cmp.MaxNativeFeedControl
import dev.garbage.max.cmp.MaxNoOpAds
import dev.garbage.max.cmp.MaxPlacement
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, qualifiers = "w400dp-h800dp")
class BannerViewportTest {
    @Test fun emptyRendererCanScrollBackIntoViewAfterAnOffscreenTimeout() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val scroll = ScrollState(0)
        val bounds = mutableListOf<androidx.compose.ui.geometry.Rect>()
        val hasView = mutableStateOf(true)
        val refresh = mutableStateOf(0)
        val height = mutableStateOf(8)
        val banner = RecordingBanner()
        val manager = object : MaxAdManager by MaxNoOpAds {
            override val canRequestAds = MutableStateFlow(true)
            override suspend fun openBanner(
                placement: MaxPlacement, configuration: MaxBannerConfiguration, onEvent: (MaxAdEvent) -> Unit,
            ) = banner
        }
        val renderer = object : MaxAdRenderer {
            @Composable override fun Banner(controller: MaxBannerControl, modifier: Modifier) {
                if (hasView.value) Box(modifier)
            }
            @Composable override fun NativeSlot(session: MaxNativeFeedControl, slotId: String, modifier: Modifier) = Unit
        }
        fun frames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
                host.get().window.decorView.draw(Canvas())
            }
        }
        try {
            host.get().setContent {
                CompositionLocalProvider(LocalMaxAdSource provides manager, LocalMaxAdRenderer provides renderer) {
                    val scrolling = if (height.value == 50) Modifier.verticalScroll(scroll) else Modifier
                    Column(Modifier.size(320.dp, height.value.dp).then(scrolling)) {
                        MaxBanner(
                            MaxPlacement("slot", MaxAdUnitIds(android = "unit")),
                            modifier = Modifier.onGloballyPositioned { bounds += it.boundsInWindow() },
                            refreshKey = refresh.value,
                        )
                        Spacer(Modifier.size(320.dp, 100.dp))
                    }
                }
            }
            frames()
            assertTrue(bounds.isNotEmpty())
            assertFalse(banner.visible, "8dp of a 50dp creative cannot be considered visible")
            height.value = 24
            frames()
            assertFalse(banner.visible)
            height.value = 25
            frames()
            assertTrue(banner.visible)
            height.value = 50
            frames()
            assertTrue(banner.visible)
            assertTrue(scroll.dispatchRawDelta(scroll.maxValue.toFloat()) > 0f)
            frames()
            assertFalse(banner.visible, "Scroll ${scroll.value}/${scroll.maxValue}, viewport bounds $bounds")
            hasView.value = false
            refresh.value++
            frames()
            assertEquals(0, banner.refreshes)
            assertTrue(scroll.dispatchRawDelta(-scroll.value.toFloat()) < 0f)
            frames()
            assertTrue(banner.visible)
            assertEquals(1, banner.refreshes)
        } finally {
            host.pause().stop().destroy()
        }
    }

    private class RecordingBanner : MaxBannerControl {
        override val state = MutableStateFlow<MaxLoadState>(MaxLoadState.Idle)
        var visible = false
        var refreshes = 0
        override suspend fun setVisible(visible: Boolean) { this.visible = visible }
        override suspend fun load(timeout: kotlin.time.Duration) = MaxLoadState.Idle
        override suspend fun refresh(timeout: kotlin.time.Duration) = MaxLoadState.Idle
        override suspend fun enqueueRefresh() { refreshes++ }
        override suspend fun close() = Unit
    }
}
