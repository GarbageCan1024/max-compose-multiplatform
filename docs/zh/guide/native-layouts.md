# Native 布局

在 MAX 后台为 Native 广告单元配置手动绑定，创建[广告位](./placements.md)。iOS 广告位可能返回 Google 广告时，请在首次预加载前[配置 Google Native 容器](./ios.md#google-中介的-native-广告)。

[初始化](./initialization.md)后，调用 `MaxNativeAd(placement)` 即可展示默认卡片。也可将 `MaxNativeTemplates.compact()`、`medium()` 或 `feedCard()` 作为布局传入。各模板均支持 `MaxNativePalette` 配色和本地化广告标识 `adLabel`。

## 在 commonMain 自定义卡片

每个 `asset(...)` 都为素材预留位置。MAX 原生视图负责素材绑定、点击与曝光。请向 `ArticleAd` 传入本地化广告标识，例如“广告”。

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.*
import dev.garbage.max.cmp.nativead.*

fun articleAdLayout(adLabel: String) = maxNativeAdLayout(gapDp = 8) {
    row(gapDp = 8, verticalAlignment = MaxNativeAlignment.Center) {
        attribution(adLabel, box = MaxNativeBox().wrapContentHeight())
        asset(MaxNativeAsset.PrivacyOptions)
    }
    asset(MaxNativeAsset.Media)
    row(gapDp = 8, verticalAlignment = MaxNativeAlignment.Center) {
        asset(
            MaxNativeAsset.Icon,
            heightDp = 48,
            box = MaxNativeBox(widthDp = 48, clip = MaxNativeClip.Circle),
        )
        asset(
            MaxNativeAsset.Title,
            box = MaxNativeBox().wrapContentHeight(),
            textStyle = MaxNativeTextStyle(
                sizeSp = 17, color = 0xff172554.toInt(), bold = true, maxLines = 2,
            ),
        )
    }
    callToAction(MaxNativeButtonStyle(cornerRadiusDp = 12))
}

@Composable
fun ArticleAd(placement: MaxPlacement, adLabel: String) {
    val layout = remember(adLabel) { articleAdLayout(adLabel) }
    MaxNativeAd(placement, layout)
}
```

`articleAdLayout` 也可用于[信息流或广告池](./native-feeds.md)。要复用 Compose 字体，可在可组合函数中创建 `MaxNativeSlotStyle(family = rememberMaxNativeFontFamily(fontFamily))`，再传给 `asset`。

## 离线预览

`MaxNativeLayoutPreview` 使用模拟素材，无需初始化 MAX，也不会请求广告。

```kotlin
@Composable
fun ArticleAdPreview() {
    val layout = remember { articleAdLayout("广告") }
    MaxNativeLayoutPreview(layout, mediaAspectRatio = 16.0 / 9.0)
}
```

传入 `assets` 映射可试用长标题或省略图标。使用 `layout.preview(widthDp = 320.0)` 查看测量结果，使用 `validateMaxNativeAdLayout { … }` 检查素材声明。

## 布局要求

- 必须包含标题、广告标识和隐私选项各一个，每种素材最多声明一次。为 `PrivacyOptions` 留出至少 32 × 32 dp 的可用空间。
- 提供有界宽度和足够高度。可选素材缺失时默认折叠。文本使用 `wrapContentHeight()` 适配大字号，设置按钮内边距时要为文字留出空间。
- 裁剪标题、广告标识、隐私控件或操作按钮可能导致广告无法展示。请将关闭按钮等宿主控件放在广告视图外。
