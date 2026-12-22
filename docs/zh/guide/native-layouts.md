# Native 布局

使用 `MaxNativeAd(placement)` 展示内置卡片。需要自定义布局时，在 `commonMain` 声明素材并将布局传给 `MaxNativeAd`。

```kotlin
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxNativeAd
import dev.garbage.max.cmp.nativead.*

val nativeLayout = maxNativeAdLayout(gapDp = 8) {
    row(gapDp = 8) {
        asset(MaxNativeAsset.Icon)
        column(gapDp = 2) {
            attribution("Sponsored")
            asset(MaxNativeAsset.Title,
                textStyle = MaxNativeTextStyle(sizeSp = 17, bold = true, maxLines = 2))
            asset(MaxNativeAsset.Advertiser)
        }
        asset(MaxNativeAsset.PrivacyOptions)
    }
    asset(MaxNativeAsset.Media)
    asset(MaxNativeAsset.Body)
    asset(MaxNativeAsset.CallToAction)
}

@Composable
fun ArticleAd(articleNative: MaxPlacement) {
    MaxNativeAd(articleNative, nativeLayout, Modifier.fillMaxWidth())
}
```

使用顶层属性或 `remember` 保持布局实例稳定。布局需包含标题、本地化广告标识与隐私选项槽位，每种素材最多声明一次，隐私点击区域至少预留 32 个逻辑单位。提供有界宽度和足够高度；缺少的可选素材会省略，空间不足的布局不会挂载。不要用 Compose 点击处理或遮罩拦截原生广告交互。MAX Native 广告位需配置为手动绑定。

| 布局需求 | API |
| --- | --- |
| 容器与间距 | `row`、`column`、`box`、`spacer`、分边 `MaxNativeInsets` |
| 尺寸与位置 | `MaxNativeBox`、`MaxNativeSize`、权重、最小／最大尺寸、比例、宽高比、偏移、主轴／交叉轴对齐 |
| 外观 | 背景、边框、透明度、圆角、裁剪、层叠与阴影 |
| 文本与 CTA | `MaxNativeTextStyle`、`MaxNativeSlotStyle`、`MaxNativeButtonStyle`、`callToAction` |
| 字体 | `rememberMaxNativeFontFamily` 支持 Compose／资源字体，也可使用原生字体名、系统字体或字体字节 |
| 模板 | `MaxNativeTemplates.compact`、`medium`、`feedCard`，配合 `MaxNativePalette` |
| 离线预览 | `MaxNativeLayoutPreview(layout)`、`layout.preview`、`validateMaxNativeAdLayout` |

文本可使用内容高度（`MaxNativeBox().wrapContentHeight()`）适配辅助功能字号，iOS Dynamic Type 会重新测量已绑定视图。标题、CTA、广告标识与隐私控件需保持可见，请检查偏移和父级样式生效后的最终位置。必要目标越界、被裁剪、被遮挡或叠加后的透明度不高于 0.01 时，布局会被拒绝。请确保隐私按钮清晰可见，并为广告标识、标题和 CTA 设置可见的文字颜色。设置 CTA 内边距后应为文字留出空间，内边距占满内容区域时无法挂载。预览不会请求广告。

同一布局可用于广告位、[Native 信息流](./native-feeds.md)、`MaxNativePool` 或 `MaxNativeLease`。Composition 管理自己领取的租约；手动领取的租约和素材池由所有者关闭，包括从未成功附着的租约。
