package dev.garbage.max.cmp.compose

import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.garbage.max.cmp.MaxAdManager
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxNativeFeedControl
import dev.garbage.max.cmp.MaxNativeFeedLimits
import dev.garbage.max.cmp.MaxNativeFeedManager
import dev.garbage.max.cmp.MaxNativeFeedStatus
import dev.garbage.max.cmp.MaxNativeFeedWindow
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
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, qualifiers = "w400dp-h800dp")
class NativeFeedViewportTest {
    @Test fun evictedScreenReacquiresItsSessionOnlyWhenEnabledAgain() {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val enabled = mutableStateOf(true)
        val addSecond = mutableStateOf(false)
        val source = object : MaxAdManager by MaxNoOpAds {
            override val canRequestAds = MutableStateFlow(true)
        }
        val manager = MaxNativeFeedManager(1, 1, MaxNativeFeedLimits(maxSessions = 1, maxInactiveSessions = 0))
        val placement = MaxPlacement("feed", MaxAdUnitIds(android = "unit"))
        val window = MaxNativeFeedWindow(emptyList())
        var first: MaxNativeFeedControl? = null
        fun frames() {
            repeat(7) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
                host.get().window.decorView.draw(Canvas())
            }
        }
        try {
            host.get().setContent {
                CompositionLocalProvider(LocalMaxAdSource provides source) {
                    Box(Modifier.size(100.dp))
                    val current = rememberMaxNativeFeed("first", placement, window, enabled = enabled.value, manager = manager)
                    SideEffect { first = current }
                    if (addSecond.value) rememberMaxNativeFeed("second", placement, window, enabled = false, manager = manager)
                }
            }
            frames()
            val prior = assertNotNull(first)
            assertEquals(MaxNativeFeedStatus.Active, prior.status.value)
            enabled.value = false
            frames()
            assertEquals(MaxNativeFeedStatus.Parked, prior.status.value)
            addSecond.value = true
            frames()
            assertEquals(MaxNativeFeedStatus.Closed, prior.status.value)
            assertEquals(0, manager.state.value.sessions)
            enabled.value = true
            frames()
            assertNotSame(prior, first)
            assertEquals(MaxNativeFeedStatus.Active, first?.status?.value)
        } finally {
            host.pause().stop().destroy()
        }
    }
}
