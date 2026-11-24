@file:OptIn(dev.garbage.max.cmp.MaxPlatformViewApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.garbage.max.cmp.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import dev.garbage.max.cmp.MaxBannerControl
import dev.garbage.max.cmp.MaxBannerController
import dev.garbage.max.cmp.MaxEmbeddedView
import dev.garbage.max.cmp.MaxNativeLayout
import dev.garbage.max.cmp.MaxNativeLease
import dev.garbage.max.cmp.createMaxNativeView
import dev.garbage.max.cmp.nativead.MaxNativeAdLayout
import platform.UIKit.UIView

@Composable
internal actual fun PlatformBanner(controller: MaxBannerControl, modifier: Modifier) {
    val view = (controller as? MaxBannerController<*>)?.views?.collectAsState()?.value as? UIView ?: return
    key(view) {
        UIKitView(
            factory = { view },
            modifier = modifier,
            properties = UIKitInteropProperties(isNativeAccessibilityEnabled = true),
        )
    }
}

@Composable
internal actual fun PlatformNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeLayout,
    modifier: Modifier,
    visible: Boolean,
) {
    NativeAdInterop(modifier, visible) { createMaxNativeView(lease, layout) }
}

@Composable
internal actual fun PlatformNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeAdLayout,
    widthDp: Double,
    modifier: Modifier,
    visible: Boolean,
) {
    NativeAdInterop(modifier, visible) { createMaxNativeView(lease, layout, widthDp) }
}

@Composable
private fun NativeAdInterop(
    modifier: Modifier,
    visible: Boolean,
    create: () -> MaxEmbeddedView<UIView>,
) {
    val binding = remember { IosViewBinding() }
    UIKitView(
        factory = { create().also { binding.handle = it }.view },
        modifier = modifier,
        properties = UIKitInteropProperties(isNativeAccessibilityEnabled = true),
        onRelease = { binding.close() },
        update = { binding.update(visible) },
    )
}

private class IosViewBinding {
    var handle: MaxEmbeddedView<UIView>? = null

    fun update(visible: Boolean) {
        handle?.setVisible(visible)
    }

    fun close() {
        handle?.close()
        handle = null
    }
}
