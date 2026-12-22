package dev.garbage.max.cmp

import android.app.Activity
import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidMaxPresenterTest {
    @Test fun pausingLatestResumedActivityFallsBackToPreviousPresenter() {
        val callbacks = maxPlatform() as Application.ActivityLifecycleCallbacks
        val first = Robolectric.buildActivity(Activity::class.java).setup().get()
        val second = Robolectric.buildActivity(Activity::class.java).setup().get()
        try {
            callbacks.onActivityResumed(first)
            callbacks.onActivityResumed(second)
            callbacks.onActivityResumed(second)
            assertSame(second, maxBannerContext())
            callbacks.onActivityPaused(second)
            assertTrue(maxPlatform().hasPresentationHost)
            assertSame(first, maxBannerContext())
            callbacks.onActivityResumed(second)
            second.finish()
            assertSame(first, maxBannerContext())
            callbacks.onActivityDestroyed(second)
            assertSame(first, maxBannerContext())
            callbacks.onActivityPaused(first)
            assertFalse(maxPlatform().hasPresentationHost)
        } finally {
            callbacks.onActivityStopped(first)
            callbacks.onActivityStopped(second)
        }
    }
}
