package dev.garbage.max.cmp.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MaxCmpAndroidApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        configureAndroidHost(this)
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaxCmpApplication(
                AppAdIds(
                    BuildConfig.MAX_APP_SDK_KEY,
                    BuildConfig.MAX_APP_BANNER,
                    BuildConfig.MAX_APP_INTERSTITIAL,
                    BuildConfig.MAX_APP_REWARDED,
                    BuildConfig.MAX_APP_NATIVE,
                    BuildConfig.MAX_APP_APP_OPEN,
                    BuildConfig.MAX_APP_TEST_DEVICE_IDS,
                    BuildConfig.MAX_APP_UMP_APP_ID,
                    BuildConfig.MAX_APP_UMP_TEST_DEVICE_IDS,
                ),
            )
        }
    }
}
