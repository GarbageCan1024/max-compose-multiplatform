@file:OptIn(dev.garbage.max.cmp.MaxPlatformViewApi::class)

package dev.garbage.max.cmp.compose

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.garbage.max.cmp.MaxBannerControl
import dev.garbage.max.cmp.MaxBannerController
import dev.garbage.max.cmp.MaxEmbeddedView
import dev.garbage.max.cmp.MaxNativeLayout
import dev.garbage.max.cmp.MaxNativeLease
import dev.garbage.max.cmp.createMaxNativeView
import dev.garbage.max.cmp.nativead.MaxNativeAdLayout

@Composable
internal actual fun PlatformBanner(controller: MaxBannerControl, modifier: Modifier) {
    val view = (controller as? MaxBannerController<*>)?.views?.collectAsState()?.value as? View ?: return
    key(view) {
        AndroidView(factory = { view }, modifier = modifier)
    }
}

@Composable
internal actual fun PlatformNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeLayout,
    modifier: Modifier,
    visible: Boolean,
) {
    NativeAdInterop(modifier, visible) { context -> createMaxNativeView(context, lease, layout) }
}

@Composable
internal actual fun PlatformNativeAd(
    lease: MaxNativeLease,
    layout: MaxNativeAdLayout,
    widthDp: Double,
    modifier: Modifier,
    visible: Boolean,
) {
    NativeAdInterop(modifier, visible) { context -> createMaxNativeView(context, lease, layout, widthDp) }
}

@Composable
private fun NativeAdInterop(
    modifier: Modifier,
    visible: Boolean,
    create: (android.content.Context) -> MaxEmbeddedView<View>,
) {
    val binding = remember { AndroidViewBinding() }
    AndroidView(
        factory = { context -> create(context).also { binding.handle = it }.view },
        modifier = modifier,
        onRelease = { binding.close() },
        update = { binding.update(visible) },
    )
}

private class AndroidViewBinding {
    var handle: MaxEmbeddedView<View>? = null

    fun update(visible: Boolean) {
        handle?.setVisible(visible)
    }

    fun close() {
        handle?.close()
        handle = null
    }
}
