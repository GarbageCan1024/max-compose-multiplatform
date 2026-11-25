# 引入依赖 {#installation}

在 KMP 工程中配置仓库并添加依赖：

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

```kotlin
// Your shared module's build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:{{ sdkVersion }}")
    }
}
```

`max-cmp-compose` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目，可在 `commonMain` 中改为依赖 `dev.garbage.max.cmp:max-cmp-core:{{ sdkVersion }}`。

需要链接独立 Kotlin/Native 可执行文件（包括 iOS 测试）的共享模块，同时应用同版本 iOS Gradle 插件：

```kotlin
plugins {
    id("dev.garbage.max.cmp.max-cmp-ios") version "{{ sdkVersion }}"
}
```

插件为这些可执行文件提供经过校验的 MAX、UMP Framework；Xcode 应用仍需链接 [iOS 接入指南](./ios)中的 Swift Package。SDK 与插件版本应保持一致。

源码构建环境与 PR 检查见[贡献指南（英文）](https://github.com/GarbageCan1024/max-compose-multiplatform/blob/master/CONTRIBUTING.md)。
