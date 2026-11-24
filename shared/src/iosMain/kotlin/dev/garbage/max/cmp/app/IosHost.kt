package dev.garbage.max.cmp.app

import dev.garbage.max.cmp.MaxAdUnitIds

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun createMaxCmpViewController(config: AppAdIds): UIViewController =
    ComposeUIViewController { MaxCmpApplication(config) }

internal actual fun hostAdUnitIds(id: String): MaxAdUnitIds = MaxAdUnitIds(ios = id)
