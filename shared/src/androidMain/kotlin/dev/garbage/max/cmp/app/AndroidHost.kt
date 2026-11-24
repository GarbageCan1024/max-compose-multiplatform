package dev.garbage.max.cmp.app

import dev.garbage.max.cmp.MaxAdUnitIds

import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

fun configureAndroidHost(application: Application) {
    installMaxAndroid(application)
}

internal actual fun hostAdUnitIds(id: String): MaxAdUnitIds = MaxAdUnitIds(android = id)
