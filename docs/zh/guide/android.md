# 配置 Android 宿主

在 `shared` 模块[引入 SDK](./installation.md) 后，确认 Android 应用已通过 `implementation(project(":shared"))` 依赖该模块。Gradle 会自动引入 MAX 和 Google UMP。

## R8 混淆

`max-cmp-core` 和 `max-cmp-compose` 的 Android AAR 保留原始类名，并自带 R8 消费规则。宿主应用开启 R8 时，Android Gradle 插件会自动合并这些规则。无需为 MAX CMP 添加 `-keep`、`-dontwarn` 或复制规则文件。Maven 同时提供 `-sources.jar`，可在 Android Studio 中跳转到 Kotlin 源码。

宿主自行决定是否混淆应用代码。额外引入的中介适配器按各广告网络的要求配置。

## 设置 JVM 目标版本

使用 JDK 17，将 Android 应用的 Java 和 Kotlin 编译目标都设为 17。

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

在多窗口模式下，MAX CMP 优先使用最近恢复且可用的 Activity。该 Activity 暂停或销毁后，仍处于恢复状态的其他 Activity 可以接替展示。没有可用 Activity 时，请等待应用回到前台再请求表单或全屏广告。

## 配置应用清单

在 `AndroidManifest.xml` 中注册实际使用的应用类。使用默认 UMP 流程时，填写 Android 的 Google 应用 ID，并将相同的值传给 `MaxConsentConfiguration.expectedGoogleAppId`。

```xml
<application android:name="com.example.app.AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

按所选广告网络的要求添加[中介适配器](./mediation.md)、广告标识符依赖和清单条目。Activity 进入前台后，在 [commonMain 中初始化 MAX](./initialization.md)。
