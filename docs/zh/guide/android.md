# 配置 Android 宿主

KMP 项目在 `shared` 模块[引入 SDK](./installation.md) 后，确认 Android 应用已通过 `implementation(project(":shared"))` 依赖该模块。Gradle 会自动引入 MAX 和 Google UMP。

不使用 KMP 的 Kotlin 应用请直接查看[原生 Android 项目](#原生-android-项目)。

## 设置 JVM 目标版本

将 Android 应用的 Java 和 Kotlin 编译目标都设为 17。

```kotlin
// androidApp/build.gradle.kts
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
```

如果共享模块使用 `com.android.kotlin.multiplatform.library`，在 `kotlin { android { … } }` 内设置 `compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }`。

## 注册 Android 生命周期回调

在 `shared/src/androidMain` 中提供一个函数，供应用注册 `Application`。这样应用模块无需直接依赖 SDK。将下方的 `com.example.app` 统一替换为你的包名。

```kotlin
// shared/src/androidMain/kotlin/com/example/app/AndroidHost.kt
package com.example.app

import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

fun configureAndroidHost(application: Application) {
    installMaxAndroid(application)
}
```

在首个 Activity 恢复前，从 `Application.onCreate()` 调用该函数一次。已有 `Application` 子类时，直接在其中添加调用。

```kotlin
// androidApp/src/main/kotlin/com/example/app/AdsApplication.kt
package com.example.app

import android.app.Application

class AdsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        configureAndroidHost(this)
    }
}
```

## 配置应用清单

在 `AndroidManifest.xml` 中注册实际使用的应用类。使用默认 UMP 流程时，填写 Android 的 Google 应用 ID。如果设置了 `MaxConsentConfiguration.expectedGoogleAppId`，请传入同一个 ID。

```xml
<application android:name="com.example.app.AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

按所选广告网络的要求添加[中介适配器](./mediation.md)、广告标识符依赖和清单条目。Activity 恢复前台后，在 [commonMain 中初始化 MAX](./initialization.md)。

## R8 混淆

两个 AAR 均未预混淆，自带 R8 消费规则。宿主开启 R8 后，Gradle 会自动合并规则，无需为 MAX CMP 额外配置。中介适配器请按各广告网络的要求配置。

## 原生 Android 项目

直接在 Android 应用模块接入，跳过 `shared` 模块、`androidMain` 封装和 iOS 配置。确认 [minSdk 至少为 26](./compatibility.md)，[JVM 编译目标为 17](#设置-jvm-目标版本)，并在 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 中配置 `google()` 和 `mavenCentral()`。

### 选择依赖

在 `app/build.gradle.kts` 的 `dependencies` 中选择以下一个依赖。Gradle 会选择 Android AAR 并自动引入 MAX 和 UMP。[中介适配器](./mediation.md)按需单独添加。

::: code-group

```kotlin [Jetpack Compose]
dependencies {
    implementation("io.github.garbagecan1024:max-cmp:{{ sdkVersion }}")
}
```

```kotlin [XML/View]
dependencies {
    implementation("io.github.garbagecan1024:max-cmp-core:{{ sdkVersion }}")
}
```

:::

- **Jetpack Compose** — `max-cmp` 已包含 `max-cmp-core`。沿用现有的 Jetpack Compose 配置和 Kotlin Compose 编译器插件，无需应用 KMP 或 Compose Multiplatform Gradle 插件。
- **XML/View** — `max-cmp-core` 可在不引入 Compose 的情况下展示全屏和 Banner 广告。如果使用 `ComposeView` 混合布局，请启用 Compose 并改用 `max-cmp`。

### 注册并初始化 MAX

在已有的 `Application.onCreate()` 中直接调用一次 `installMaxAndroid(this)`。如果还没有自定义 `Application`，可使用下方示例，替换包名并按[清单示例](#配置应用清单)注册。默认 [UMP 流程](./consent.md)需要配置当前 Android 应用的 Google 应用 ID 和隐私消息。

```kotlin
package com.example.app

import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

class AdsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installMaxAndroid(this)
    }
}
```

两种 UI 均可使用以下函数。示例使用 AndroidX 的 `ComponentActivity` 和 Lifecycle（`androidx.activity:activity`、`androidx.lifecycle:lifecycle-runtime-ktx`）。在入口 Activity 的 `onCreate()` 中或收到远程 SDK Key 后调用一次 `startMax(sdkKey, ::onAdError)`，自行实现 `onAdError(MaxAdError)` 回调。函数会等待 Activity 恢复到前台后再[初始化 MAX](./initialization.md)。

```kotlin
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.garbage.max.cmp.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

fun ComponentActivity.startMax(sdkKey: String, onFailure: (MaxAdError) -> Unit) {
    lifecycleScope.launch {
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        val result = MaxAds.initialize(MaxConfiguration(sdkKey = sdkKey))
        if (result is MaxInitializationState.Failed) onFailure(result.error)
    }
}
```

默认情况下，UMP 允许请求广告后，MAX 在每个进程中初始化一次。手动加载[插屏、激励等广告](./full-screen.md)前需确认 `MaxAds.canRequestAds.value` 为 `true`。[广告位](./placements.md)只需填写 Android 广告单元 ID。

### Jetpack Compose

在现有 Compose 界面中调用 `HomeBanner(bannerId)`。[Banner](./banner.md) 和 [Native](./native-layouts.md) 组件会自动观察请求许可。不同广告格式应使用各自的 MAX 广告单元 ID。

```kotlin
import androidx.compose.runtime.Composable
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxBanner

@Composable
fun HomeBanner(bannerId: String) {
    MaxBanner(
        placement = MaxPlacement("home_banner", MaxAdUnitIds(android = bannerId)),
    )
}
```

### XML 和 View

为标准 Banner 单独预留 320 × 50 dp 的容器。在 Activity 的 `onCreate()` 中，先执行 `setContentView(...)`，再调用一次 `bindHomeBanner(requireNotNull(findViewById(R.id.banner_slot)), bannerId)`。

```xml
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/banner_slot"
    android:layout_width="320dp"
    android:layout_height="50dp" />
```

```kotlin
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.garbage.max.cmp.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

fun ComponentActivity.bindHomeBanner(slot: FrameLayout, bannerId: String) {
    val placement = MaxPlacement("home_banner", MaxAdUnitIds(android = bannerId))
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            combine(MaxAds.canRequestAds, MaxAds.adInventoryRevision) { allowed, revision ->
                if (allowed) revision else null
            }.collectLatest { revision ->
                if (revision == null) return@collectLatest
                val banner = openMaxBannerController(slot.context, placement)
                try {
                    banner.setVisible(true)
                    banner.views.collect { view ->
                        slot.removeAllViews()
                        if (view != null) slot.addView(view)
                    }
                } finally {
                    slot.removeAllViews()
                    banner.close()
                }
            }
        }
    }
}
```

Banner 挂载并可见后会自动加载。示例会跟随 `views` 替换视图，在 Activity 暂停、请求许可变化或 SDK 使广告缓存失效时关闭旧控制器。如果 Activity 在前台时广告位也会隐藏，请额外调用 `banner.setVisible(...)` 同步可见性。其他尺寸请通过 [`MaxBannerConfiguration`](./banner.md) 传入以 dp 为单位的容器实测宽度。

### XML 中的 Native 广告

先将 MAX Native 广告单元设为[手动绑定](./native-layouts.md)，再选择一种展示方式。

**允许使用 Compose** — 引入 `max-cmp`，在 XML 中加入 `androidx.compose.ui.platform.ComposeView`。在 Activity 或 Fragment 的视图中，将该控件和 MAX Native 广告单元 ID 传给以下函数。

```kotlin
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import dev.garbage.max.cmp.MaxAdUnitIds
import dev.garbage.max.cmp.MaxPlacement
import dev.garbage.max.cmp.compose.MaxNativeAd

fun bindNative(slot: ComposeView, nativeId: String) {
    val placement = MaxPlacement("home_native", MaxAdUnitIds(android = nativeId))
    slot.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    slot.setContent { MaxNativeAd(placement = placement) }
}
```

**纯 View** — `max-cmp-core` 提供为 SDK 视图实现预留的底层绑定接口，需要显式声明 `@OptIn(MaxPlatformViewApi::class)`。

1. 允许请求后，用 `MaxNativePool(placement)` 创建 [Native 广告池](./native-feeds.md#手动预加载)。在协程中调用 `pool.preload(1)`，再用 `pool.take()` 获取租约。如果返回 `null`，保持广告位为空。
2. 在主线程调用 `val binding = createMaxNativeView(context, lease, MaxNativeLayout.Card)`，将 `binding.view` 挂到一个容器。素材绑定、点击和曝光由 MAX 处理。
3. 移除视图时调用 `binding.close()`。即使视图未成功挂载，也要在 `finally` 中调用 `lease.close()` 释放租约。广告池的持有者销毁时调用 `pool.close()`。
