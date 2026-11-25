# Android 配置 {#android-setup}

使用 JDK 17，并对齐 Android 应用模块的 Java 与 Kotlin 编译目标：

```kotlin
// Android app module's build.gradle.kts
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

使用 `com.android.kotlin.multiplatform.library` 的共享模块，在 `kotlin { android { … } }` 内设置 `compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }`，该 Android 目标配置同时控制 Kotlin 和已启用的 Java 编译。SDK 制品目标为 JVM 17，不限制 JDK 发行商。

在首个 Activity 恢复前，于 `Application.onCreate` 安装 Android 宿主。在 Manifest 中合并 Application 配置和 Google UMP 应用 ID：

```kotlin
import android.app.Application
import dev.garbage.max.cmp.installMaxAndroid

class AdsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installMaxAndroid(this)
    }
}
```

```xml
<application android:name=".AdsApplication">
    <meta-data
        android:name="com.google.android.gms.ads.APPLICATION_ID"
        android:value="ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy" />
</application>
```

使用 UMP 时，将 Google 应用 ID 替换为你的 Android 应用 ID。它与 MAX SDK Key、广告位 ID 不同。SDK 提供 MAX 13.6.4 和 Google UMP 4.0.0，中介适配器需另外安装；按所选网络要求补充广告标识依赖与 Manifest 配置。
