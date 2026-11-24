package dev.garbage.max.cmp

import android.content.pm.ApplicationInfo
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidMaxLoggerTest {
    @Test fun automaticModeUsesTheInstalledHostFlagAndCopiesOnlyItsValue() {
        try {
            val info = ApplicationInfo().apply { flags = ApplicationInfo.FLAG_DEBUGGABLE or ApplicationInfo.FLAG_HAS_CODE }
            installMaxLogBuildMode(info)
            assertEquals(MaxLogBuildMode.Debug, maxLogBuildMode())
            info.flags = ApplicationInfo.FLAG_HAS_CODE
            assertEquals(MaxLogBuildMode.Debug, maxLogBuildMode())
            installMaxLogBuildMode(info)
            assertEquals(MaxLogBuildMode.Release, maxLogBuildMode())
        } finally {
            installMaxLogBuildMode(ApplicationInfo())
        }
    }
}
